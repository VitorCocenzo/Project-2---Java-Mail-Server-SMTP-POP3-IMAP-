import java.io.*;
import java.net.Socket;

public class IMAPHandler extends Thread {
    private final Socket clientSocket;
    @SuppressWarnings("unused")
    private final String domain;
    private final MailStorage mailStorage;
    
    private BufferedReader in;
    private PrintWriter out;
    
    // IMAP State
    private boolean isAuthenticated = false;
    private String currentUser = null;
    private String selectedMailbox = null;
    private int sessionMessageCount = 0;

    public IMAPHandler(Socket clientSocket, String domain, MailStorage mailStorage) {
        this.clientSocket = clientSocket;
        this.domain = domain;
        this.mailStorage = mailStorage;
    }

    // Helper to send Tagged responses
    private void sendTagged(String tag, String message) {
        out.print(tag + " " + message + "\r\n");
        out.flush();
    }

    // Helper to send Untagged responses
    private void sendUntagged(String message) {
        out.print("* " + message + "\r\n");
        out.flush();
    }

    @Override
    public void run() {
        try {
            in = new BufferedReader(new InputStreamReader(clientSocket.getInputStream()));
            out = new PrintWriter(clientSocket.getOutputStream(), true);

            sendUntagged("OK IMAP server ready");

            String line;
            while ((line = in.readLine()) != null) {
                if (line.trim().isEmpty()) continue;

                System.out.println("IMAP Received: " + line); // Debug logging

                // Parse Tag and Command
                // Format: <TAG> <COMMAND> <ARGS...>
                String[] parts = line.split(" ");
                if (parts.length < 2) continue;

                String tag = parts[0];
                String command = parts[1].toUpperCase();
                
                // Handle Commands based on State
                try {
                    switch (command) {
                        case "CAPABILITY" -> {
                            sendUntagged("CAPABILITY IMAP4rev1 UID");
                            sendTagged(tag, "OK CAPABILITY completed");
                        }

                        case "NOOP" -> {
                            // If a mailbox is selected, check if new mail arrived
                            if (selectedMailbox != null) {
                                int currentCount = mailStorage.getMessageCount(currentUser, selectedMailbox);
                                if (currentCount > sessionMessageCount) {
                                    // Tell Thunderbird there are new messages
                                    sendUntagged(currentCount + " EXISTS");
                                    // Update session tracker
                                    sessionMessageCount = currentCount;
                                }
                            }
                            sendTagged(tag, "OK NOOP completed");
                        }

                        case "LOGIN" -> handleLogin(tag, parts);

                        case "LOGOUT" -> {
                            try (clientSocket) {
                                sendUntagged("BYE IMAP server logging out");
                                sendTagged(tag, "OK LOGOUT completed");
                            }
                            return; // Exit thread
                        }

                        case "APPEND" -> handleAppend(tag, line);

                        case "LIST" -> handleList(tag, line);
                        
                        case "LSUB" -> // Same as LIST for simplicity
                            handleList(tag, line);

                        case "CREATE" -> handleCreate(tag, parts);

                        case "SELECT" -> handleSelect(tag, parts);

                        case "EXPUNGE" -> handleExpunge(tag);

                        case "UID" -> {
                            if (parts.length >= 3) {
                                String subObj = parts[2].toUpperCase();
                                switch (subObj) {
                                    case "FETCH" -> handleUidFetch(tag, line);
                                    case "STORE" -> handleUidStore(tag, line);
                                    case "COPY" -> handleUidCopy(tag, line);
                                    case "SEARCH" -> handleUidSearch(tag, line);
                                    default -> sendTagged(tag, "BAD Unknown UID command");
                                }
                            } else {
                                sendTagged(tag, "BAD Missing UID arguments");
                            }
                        }

                        case "CHECK" -> sendTagged(tag, "OK CHECK completed");

                        case "CLOSE" -> // CLOSE = EXPUNGE + Deselect mailbox
                            handleClose(tag);
                        
                        case "SUBSCRIBE", "UNSUBSCRIBE" -> // Treat all folders as subscribed by default, so just return OK.
                            sendTagged(tag, "OK " + command + " completed");
                        default -> sendTagged(tag, "BAD Unknown command");
                    }
                } catch (IOException e) {
                    sendTagged(tag, "BAD Server error: " + e.getMessage());
                }
            }
        } catch (IOException e) {
            System.err.println("IMAP Error: " + e.getMessage());
        } finally {
            try { clientSocket.close(); } catch (IOException ignored) {}
        }
    }

    private void handleLogin(String tag, String[] parts) {
        if (parts.length < 4) {
            sendTagged(tag, "BAD Invalid arguments");
            return;
        }
        // Parts: TAG LOGIN USER PASS
        String user = parts[2].replace("\"", "");
        String pass = parts[3].replace("\"", "");

        if (mailStorage.validateUser(user, pass)) {
            isAuthenticated = true;
            currentUser = user;
            sendTagged(tag, "OK LOGIN completed");
        } else {
            sendTagged(tag, "NO Invalid credentials");
        }
    }

    private void handleList(String tag, String line) {
        if (!isAuthenticated) {
            sendTagged(tag, "NO Not authenticated");
            return;
        }
        
        // ROBUST PARSING: Extract the pattern accurately
        // Parse arguments: LIST "" "Pattern"
        String pattern = "";
        if (line.contains("\"")) {
            int lastQuoteIndex = line.lastIndexOf("\"");
            // Find the opening quote of the last argument
            int startQuoteIndex = line.lastIndexOf("\"", lastQuoteIndex - 1);
              
            if (lastQuoteIndex > startQuoteIndex && startQuoteIndex != -1) {
                pattern = line.substring(startQuoteIndex + 1, lastQuoteIndex);
                }
        } else {
            // Fallback for unquoted atoms
            String[] parts = line.split(" ");
            if (parts.length >= 3) {
                pattern = parts[parts.length - 1];
            }
        }

        // Get all mailboxes
        String[] boxes = mailStorage.listMailboxes(currentUser);
        
        for (String box : boxes) {
            // FILTERING: Only return what Thunderbird asked for
            // If pattern is not empty and not a wildcard (* or %), strictly filter.
            if (!pattern.isEmpty() && !pattern.equals("*") && !pattern.equals("%")) {
                if (!box.equalsIgnoreCase(pattern)) {
                    continue; // Skip folders that don't match the request
                }
            }

            StringBuilder attributes = new StringBuilder();
            
            // Determine Hierarchy (HasChildren vs HasNoChildren)
            boolean hasChildren = false;
            
            // Force "Archives" to always be treated as a parent 
            if (box.equalsIgnoreCase("Archives")) {
                hasChildren = true;
            } else {
                // Check if this box is a prefix of any other box (e.g. "Folder" is parent of "Folder/Sub")
                for (String other : boxes) {
                    if (other.startsWith(box + "/")) {
                        hasChildren = true;
                        break;
                    }
                }
            }

            // Apply only one of the hierarchy flags
            if (hasChildren) {
                attributes.append("\\HasChildren");
            } else {
                attributes.append("\\HasNoChildren");
            }

            // Add Special Role Flags
            // Note the leading space to separate from the hierarchy flag
            if (box.equalsIgnoreCase("INBOX")) attributes.append(" \\Inbox");
            else if (box.equalsIgnoreCase("Drafts")) attributes.append(" \\Drafts");
            else if (box.equalsIgnoreCase("Sent")) attributes.append(" \\Sent");
            else if (box.equalsIgnoreCase("Trash")) attributes.append(" \\Trash");
            else if (box.equalsIgnoreCase("Archives")) attributes.append(" \\Archive");

            sendUntagged("LIST (" + attributes.toString() + ") \"/\" \"" + box + "\"");
        }
        sendTagged(tag, "OK LIST completed");
    }

    private void handleCreate(String tag, String[] parts) {
        if (!isAuthenticated) {
            sendTagged(tag, "NO Not authenticated");
            return;
        }
        if (parts.length < 3) {
            sendTagged(tag, "BAD Missing argument");
            return;
        }
        String boxName = parts[2].replace("\"", "");
        if (mailStorage.createMailbox(currentUser, boxName)) {
            sendTagged(tag, "OK CREATE completed");
        } else {
            sendTagged(tag, "NO Failed to create mailbox (maybe exists?)");
        }
    }

    private void handleAppend(String tag, String line) throws IOException {
        if (!isAuthenticated) {
            sendTagged(tag, "NO Not authenticated");
            return;
        }
        
        // Parse: TAG APPEND "mailbox" [flags] [date-time] {size}
        String[] parts = line.split(" ");
        if (parts.length < 3) {
            sendTagged(tag, "BAD Missing arguments");
            return;
        }
        
        // Find the mailbox name
        String mailbox = null;
        int literalIndex = -1;
        
        for (int i = 2; i < parts.length; i++) {
            if (parts[i].startsWith("\"")) {
                // Extract mailbox name from quotes
                mailbox = parts[i].replace("\"", "");
            } else if (parts[i].startsWith("{")) {
                literalIndex = i;
                break;
            }
        }
        
        if (mailbox == null && parts.length > 2) {
            // If no quotes, use the third part as mailbox
            mailbox = parts[2].replace("\"", "");
        }
        
        if (mailbox == null) {
            sendTagged(tag, "BAD Missing mailbox name");
            return;
        }

        // Find the literal size {number}
        int size;
        try {
            if (literalIndex == -1) {
                // Look for {size} anywhere in the line
                int start = line.lastIndexOf('{');
                int end = line.lastIndexOf('}');
                if (start != -1 && end != -1) {
                    String sizeStr = line.substring(start + 1, end);
                    size = Integer.parseInt(sizeStr);
                } else {
                    sendTagged(tag, "BAD Missing literal size");
                    return;
                }
            } else {
                String sizeStr = parts[literalIndex].substring(1, parts[literalIndex].length() - 1);
                size = Integer.parseInt(sizeStr);
            }
        } catch (NumberFormatException e) {
            sendTagged(tag, "BAD Invalid size format");
            return;
        }

        // Send continuation response
        sendContinuation("Ready for literal data");

        // Read exactly 'size' characters
        char[] buffer = new char[size];
        int totalRead = 0;
        while (totalRead < size) {
            int read = in.read(buffer, totalRead, size - totalRead);
            if (read == -1) break;
            totalRead += read;
        }

        if (totalRead < size) {
            sendTagged(tag, "BAD Literal data too short");
            return;
        }

        String emailData = new String(buffer, 0, totalRead);

        // Ensure the mailbox exists
        if (!mailStorage.mailboxExists(currentUser, mailbox)) {
            mailStorage.createMailbox(currentUser, mailbox);
        }
        
        // Save the email
        try {
            mailStorage.addEmail(currentUser, mailbox, emailData);
            System.out.println("APPEND: Added email to " + mailbox + " for user " + currentUser);
            sendTagged(tag, "OK APPEND completed");
        } catch (Exception e) {
            sendTagged(tag, "NO Failed to append email: " + e.getMessage());
        }
    }

    // Helper for Continuation Requests
    private void sendContinuation(String message) {
        out.print("+ " + message + "\r\n");
        out.flush();
    }

    private void handleSelect(String tag, String[] parts) {
        if (!isAuthenticated) {
            sendTagged(tag, "NO Not authenticated");
            return;
        }
        if (parts.length < 3) {
            sendTagged(tag, "BAD Missing mailbox name");
            return;
        }
        
        String boxName = parts[2].replace("\"", "");
        
        if (mailStorage.mailboxExists(currentUser, boxName)) {
            selectedMailbox = boxName;
            int count = mailStorage.getMessageCount(currentUser, boxName);
            this.sessionMessageCount = count;
            
            // Get the real dynamic validity
            int validity = mailStorage.getUIDValidity(currentUser, boxName);
            
            sendUntagged("FLAGS (\\Answered \\Flagged \\Deleted \\Seen \\Draft)");
            sendUntagged(count + " EXISTS");
            sendUntagged("0 RECENT");
            // Send the variable
            sendUntagged("OK [UIDVALIDITY " + validity + "] UIDs valid");
            sendUntagged("OK [UIDNEXT " + (count + 1) + "] Predicted next UID");
            sendUntagged("OK [PERMANENTFLAGS (\\Answered \\Flagged \\Deleted \\Seen \\Draft \\*)] Limited");
            sendTagged(tag, "OK [READ-WRITE] SELECT completed");
        } else {
            sendTagged(tag, "NO Mailbox does not exist");
        }
    }

    private void handleUidStore(String tag, String line) {
        // Format: A1 UID STORE <range> <mode> (<flags>)
        
        String[] parts = line.split(" ");
        if (parts.length < 6) {
            sendTagged(tag, "BAD Missing arguments for STORE");
            return;
        }

        String range = parts[3];
        String mode = parts[4].toUpperCase(); // +FLAGS, -FLAGS, or FLAGS
        
        // Combine the rest of the line to get flags
        StringBuilder flagBuilder = new StringBuilder();
        for (int i = 5; i < parts.length; i++) {
            flagBuilder.append(parts[i]).append(" ");
        }
        String flags = flagBuilder.toString().trim();

        // Parse Range
        int startUid, endUid;
        int maxUid = mailStorage.getMessageCount(currentUser, selectedMailbox);
        
        try {
            if (range.contains(":")) {
                String[] r = range.split(":");
                startUid = Integer.parseInt(r[0]);
                if (r[1].equals("*")) endUid = maxUid;
                else endUid = Integer.parseInt(r[1]);
            } else {
                startUid = endUid = Integer.parseInt(range);
            }
        } catch (NumberFormatException e) {
            sendTagged(tag, "BAD Invalid range");
            return;
        }

        // Apply changes to every message in range
        for (int uid = startUid; uid <= endUid; uid++) {
            if (uid > maxUid) break;
            boolean success = mailStorage.updateFlags(currentUser, selectedMailbox, uid, mode, flags);
            
            if (success) {
                // IMAP requires to echo back the new flags
                String newFlags = mailStorage.getFlags(currentUser, selectedMailbox, uid);
                sendUntagged(uid + " FETCH (UID " + uid + " FLAGS (" + newFlags + "))");
            }
        }

        sendTagged(tag, "OK STORE completed");
    }

    private void handleUidSearch(String tag, String line) {
        // Command: A5 UID SEARCH UNDELETED HEADER Message-ID <7b088...>
        
        String[] parts = line.split(" ");
        if (parts.length < 4) {
            sendTagged(tag, "BAD Missing arguments");
            return;
        }

        // The search term is usually the last argument
        String searchTerm = parts[parts.length - 1];
        // Clean up if it's wrapped in quotes or brackets (basic cleanup)
        searchTerm = searchTerm.replace("\"", "").replace("<", "").replace(">", "");

        StringBuilder foundUids = new StringBuilder();
        
        // Iterate over all messages in the selected mailbox
        int count = mailStorage.getMessageCount(currentUser, selectedMailbox);
        for (int uid = 1; uid <= count; uid++) {
            String content = mailStorage.fetchEmailContent(currentUser, selectedMailbox, uid);
            if (content != null) {
                // Case-insensitive check for the ID
                if (content.toLowerCase().contains(searchTerm.toLowerCase())) {
                    if (foundUids.length() > 0) foundUids.append(" ");
                    foundUids.append(uid);
                }
            }
        }

        // Response: * SEARCH 1 5 8
        sendUntagged("SEARCH " + foundUids.toString());
        sendTagged(tag, "OK SEARCH completed");
    }

    private void handleUidFetch(String tag, String fullLine) {
        if (selectedMailbox == null) {
            sendTagged(tag, "NO No mailbox selected");
            return;
        }

        String[] parts = fullLine.split(" ");
        if (parts.length < 4) { 
            sendTagged(tag, "OK FETCH completed"); 
            return; 
        }

        String range = parts[3];
        
        // Basic range parsing (Handling 1:* or single number)
        int start;
        int end;
        int max = mailStorage.getMessageCount(currentUser, selectedMailbox);
        
        try {
            if (range.contains(":")) {
                String[] r = range.split(":");
                start = Integer.parseInt(r[0]);
                if (r[1].equals("*")) end = max;
                else end = Integer.parseInt(r[1]);
            } else {
                start = end = Integer.parseInt(range);
            }
        } catch (NumberFormatException e) {
            sendTagged(tag, "BAD Invalid range");
            return;
        }

        // Loop through the SEQUENCE numbers requested
        for (int i = start; i <= end; i++) {
            if (i > max) break;

            // Get the content AND the Real UID
            String content = mailStorage.fetchEmailContent(currentUser, selectedMailbox, i);
            int realUid = mailStorage.getRealUidAtSequence(currentUser, selectedMailbox, i);
            String realFlags = mailStorage.getFlags(currentUser, selectedMailbox, realUid); // Use realUid for flags too

            if (content != null && realUid != -1) {
                int byteSize = content.getBytes().length;
                StringBuilder sb = new StringBuilder();
                
                // Untagged Response: * <Sequence-Num> FETCH (...)
                sb.append("* ").append(i).append(" FETCH (");
                
                String upperLine = fullLine.toUpperCase();
                
                // UID Response
                if (upperLine.contains("UID")) {
                    // Send 'realUid'
                    sb.append("UID ").append(realUid).append(" ");
                }
                
                // FLAGS Response
                if (upperLine.contains("FLAGS")) {
                    sb.append("FLAGS (").append(realFlags).append(") ");
                }
                
                // SIZE Response
                if (upperLine.contains("RFC822.SIZE")) {
                    sb.append("RFC822.SIZE ").append(byteSize).append(" ");
                }

                // BODY/HEADER logic
                int bracketStart = fullLine.indexOf('[');
                int bracketEnd = fullLine.lastIndexOf(']');
                boolean bodyHandled = false;

                if (bracketStart != -1 && bracketEnd > bracketStart) {
                    String requestedSection = fullLine.substring(bracketStart + 1, bracketEnd);
                    String responseKey = "BODY[" + requestedSection + "]";
                    
                    if (requestedSection.toUpperCase().startsWith("HEADER")) {
                        String headers = extractHeaders(content);
                        int headerSize = headers.getBytes().length;
                        sb.append(responseKey).append(" {").append(headerSize).append("}\r\n");
                        sb.append(headers);
                        bodyHandled = true;
                    } 
                    else if (requestedSection.trim().isEmpty()) {
                        sb.append("BODY[] {").append(byteSize).append("}\r\n");
                        sb.append(content);
                        bodyHandled = true;
                    }
                }
                
                if (!bodyHandled && upperLine.contains("BODY[]")) {
                    sb.append("BODY[] {").append(byteSize).append("}\r\n");
                    sb.append(content);
                }

                sb.append(")");
                sb.append("\r\n");
                out.print(sb.toString());
                out.flush();
            }
        }

        sendTagged(tag, "OK FETCH completed");
    }

    private void handleExpunge(String tag) {
        if (selectedMailbox == null) {
            sendTagged(tag, "NO No mailbox selected");
            return;
        }

        int maxUid = mailStorage.getMessageCount(currentUser, selectedMailbox);
        
        // Iterate backwards to avoid index shifting issues      
        for (int uid = 1; uid <= maxUid; uid++) {
            String flags = mailStorage.getFlags(currentUser, selectedMailbox, uid);
            if (flags.contains("\\Deleted")) {
                boolean deleted = mailStorage.deleteEmail(currentUser, selectedMailbox, uid);
                if (deleted) {
                    System.out.println("Expunged message UID: " + uid);
                }
            }
        }
        
        sendTagged(tag, "OK EXPUNGE completed");
    }

    private void handleClose(String tag) {
        if (selectedMailbox != null) {
            // CLOSE implies EXPUNGE silently 
            
            // Run Expunge Logic
            int maxUid = mailStorage.getMessageCount(currentUser, selectedMailbox);
            for (int uid = 1; uid <= maxUid; uid++) {
                String flags = mailStorage.getFlags(currentUser, selectedMailbox, uid);
                if (flags.contains("\\Deleted")) {
                    mailStorage.deleteEmail(currentUser, selectedMailbox, uid);
                }
            }
            
            // Deselect
            selectedMailbox = null; 
            sessionMessageCount = 0;
        }
        sendTagged(tag, "OK CLOSE completed");
    }

    private void handleUidCopy(String tag, String line) {
        // Command: A6 UID COPY 2 "Junk"
        String[] parts = line.split(" ");
        if (parts.length < 5) {
            sendTagged(tag, "BAD Missing arguments");
            return;
        }

        String range = parts[3];
        String targetMailbox = parts[4].replace("\"", "");

        // Basic range parsing
        int startUid, endUid;
        try {
            if (range.contains(":")) {
                String[] r = range.split(":");
                startUid = Integer.parseInt(r[0]);
                endUid = r[1].equals("*") ? mailStorage.getMessageCount(currentUser, selectedMailbox) : Integer.parseInt(r[1]);
            } else {
                startUid = endUid = Integer.parseInt(range);
            }
        } catch (NumberFormatException e) {
            sendTagged(tag, "BAD Invalid range");
            return;
        }

        // Create target mailbox if missing
        if (!mailStorage.mailboxExists(currentUser, targetMailbox)) {
            mailStorage.createMailbox(currentUser, targetMailbox);
        }

        //int copiedCount = 0;
        for (int uid = startUid; uid <= endUid; uid++) {
            String content = mailStorage.fetchEmailContent(currentUser, selectedMailbox, uid);
            if (content != null) {
                try {
                    mailStorage.addEmail(currentUser, targetMailbox, content);
                } catch (Exception e) {
                    sendTagged(tag, "NO Failed to copy message UID " + uid + ": " + e.getMessage());
                    return;
                }
                //copiedCount++;
            }
        }

        sendTagged(tag, "OK COPY completed");
    }

    // Helper method to extract headers from email content
    private String extractHeaders(String emailContent) {
        StringBuilder headers = new StringBuilder();
        String[] lines = emailContent.split("\r\n");
        for (String line : lines) {
            if (line.trim().isEmpty()) {
                break; // Stop at first empty line
            }
            headers.append(line).append("\r\n");
        }
        headers.append("\r\n"); // Add the final empty line that separates headers from body
        return headers.toString();
    }
}