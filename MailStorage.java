import java.io.*;
import java.util.*;

public class MailStorage implements Serializable {
    public static final char PATH_SEPARATOR = '/';
    public static final String MAIL_STORAGE_DIR = "mailstorage";
    public static final String DEFAULT_MAILBOX_PATH = "INBOX";

    private Map<String, Object> userLockMap = new HashMap<>();

    public MailStorage() {
        try {
            File dataDir = new File(MAIL_STORAGE_DIR);
            if (!dataDir.exists()) {
                if (dataDir.mkdirs()) {
                    System.out.println("MAILSTOR|Created directory: " + dataDir.getAbsolutePath());
                } else {
                    System.err.println("MAILSTOR|Failed to create directory: " + dataDir.getAbsolutePath());
                }
            } else {
                System.out.println("MAILSTOR|Directory already exists: " + dataDir.getAbsolutePath());
            }
        } catch (SecurityException e) {
            System.err.println("MAILSTOR|Permission denied creating directory: " + e.getMessage());
        }
    }


    public void addUser(String username, String password) {
        synchronized (this) {
            if (!userLockMap.containsKey(username)) {
                userLockMap.put(username, new Object());
            }
        }

        initUserRoot(username);
        initUserData(username, password);

        addMailbox(username, DEFAULT_MAILBOX_PATH);

        // Standard mailbox for IMAP clients
        addMailbox(username, "Sent");             
        addMailbox(username, "Trash");             
        addMailbox(username, "Drafts");
        addMailbox(username, "Archive");           
    }

    private void initUserRoot(String username) {
        synchronized (userLockMap.get(username)) {
            try {
                File userDir = new File(MAIL_STORAGE_DIR + PATH_SEPARATOR + username);
                if (!userDir.exists()) {
                    if (userDir.mkdirs()) {
                        System.out.println("MAILSTOR|Created user directory: " + userDir.getAbsolutePath());
                    } else {
                        System.err.println("MAILSTOR|Failed to create user directory: " + userDir.getAbsolutePath());
                    }
                } else {
                    System.out.println("MAILSTOR|User directory already exists: " + userDir.getAbsolutePath());
                }
            } catch (SecurityException e) {
                System.err.println("MAILSTOR|Permission denied creating user directory: " + e.getMessage());
            }
        }
    }

    private void initUserData(String username, String password) {
        synchronized (userLockMap.get(username)) {
            File dataFile = new File(MAIL_STORAGE_DIR + PATH_SEPARATOR + username + PATH_SEPARATOR + "data.txt");
            try {
                if (dataFile.createNewFile()) {
                    System.out.println("MAILSTOR|Created user data file: " + dataFile.getAbsolutePath());
                    try (FileWriter writer = new FileWriter(dataFile)) {
                        writer.write("Password: " + password + "\n");
                        writer.write("UIDValidityNext: 1\n");
                    } catch (IOException e) {
                        System.err.println("MAILSTOR|Error writing to user data file: " + e.getMessage());
                    }
                } else {
                    System.err.println("MAILSTOR|Failed to create user data file: " + dataFile.getAbsolutePath());
                }
            } catch (IOException e) {
                System.err.println("MAILSTOR|Error creating user data file: " + e.getMessage());
            }
        }
    }

    private int getNextUIDValidity(String username) { // Reads from user data file and increments UIDValidityNext
        synchronized (userLockMap.get(username)) {
            File userDir = new File(MAIL_STORAGE_DIR + PATH_SEPARATOR + username);
            File dataFile = new File(userDir.getAbsolutePath() + PATH_SEPARATOR + "data.txt");
            int uidValidityNext = 0;
            try (BufferedReader reader = new BufferedReader(new FileReader(dataFile))) {
                List<String> lines = new ArrayList<>();
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.startsWith("UIDValidityNext: ")) {
                        uidValidityNext = Integer.parseInt(line.substring(17).trim());
                        lines.add("UIDValidityNext: " + (uidValidityNext + 1));
                    } else {
                        lines.add(line);
                    }
                }
                if (uidValidityNext == 0) {
                    // If not found, initialize it
                    uidValidityNext = (int) (System.currentTimeMillis() / 1000);
                    lines.add("UIDValidityNext: " + (uidValidityNext + 1));
                }
                try (FileWriter writer = new FileWriter(dataFile)) {
                    for (String l : lines) {
                        writer.write(l + "\n");
                    }
                } catch (IOException e) {
                    System.err.println("MAILSTOR|Error writing to user data file: " + e.getMessage());
                }
            } catch (IOException e) {
                System.err.println("MAILSTOR|Error reading user data file: " + e.getMessage());
            }
            return uidValidityNext;
        }
    }

    public synchronized  boolean userExists(String username) {
        File userDir = new File(MAIL_STORAGE_DIR + PATH_SEPARATOR + username);
        return userDir.exists() && userDir.isDirectory();
    }

    public boolean validateUser(String username, String password) {
        if (userExists(username)) {
            synchronized (userLockMap.get(username)) {
                File dataFile = new File(MAIL_STORAGE_DIR + PATH_SEPARATOR + username + PATH_SEPARATOR + "data.txt");
                try (BufferedReader reader = new BufferedReader(new FileReader(dataFile))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.startsWith("Password: ")) {
                            String storedPassword = line.substring(10).trim();
                            return storedPassword.equals(password);
                        }
                    }
                } catch (IOException e) {
                    System.err.println("MAILSTOR|Error reading user data file: " + e.getMessage());
                }
            }
        }
        return false;
    }

    public void addMailbox(String username, String path) {
        if (!userExists(username)) {
            System.err.println("MAILSTOR|User does not exist: " + username);
            return;
        }
        synchronized (userLockMap.get(username)) {
            File mailboxDir = new File(MAIL_STORAGE_DIR + PATH_SEPARATOR + username + PATH_SEPARATOR + path);
            if (!mailboxDir.exists()) {
                if (mailboxDir.mkdirs()) {
                    System.out.println("MAILSTOR|Created mailbox directory: " + mailboxDir.getAbsolutePath());
                    initMailboxData(username, path, getNextUIDValidity(username));
                } else {
                    System.err.println("MAILSTOR|Failed to create mailbox directory: " + mailboxDir.getAbsolutePath());
                }
            } else {
                System.out.println("MAILSTOR|Mailbox directory already exists: " + mailboxDir.getAbsolutePath());
            }
        }
    }

    private void initMailboxData(String username, String path, int UIDValidity) {
        synchronized (userLockMap.get(username)) {
            File dataFile = new File(MAIL_STORAGE_DIR + PATH_SEPARATOR + username + PATH_SEPARATOR + path + PATH_SEPARATOR + "data.txt");
            try {
                if (dataFile.createNewFile()) {
                    System.out.println("MAILSTOR|Created mailbox data file: " + dataFile.getAbsolutePath());
                    try (FileWriter writer = new FileWriter(dataFile)) {
                        writer.write("UIDValidity: " + UIDValidity + "\n");
                        writer.write("UIDNext: 1\n");
                    } catch (IOException e) {
                        System.err.println("MAILSTOR|Error writing to mailbox data file: " + e.getMessage());
                    }
                } else {
                    System.err.println("MAILSTOR|Failed to create mailbox data file: " + dataFile.getAbsolutePath());
                }
            } catch (IOException e) {
                System.err.println("MAILSTOR|Error creating mailbox data file: " + e.getMessage());
            }
        }
    }

    private int getNextUID(String username, String path) {
        synchronized (userLockMap.get(username)) {
            File mailboxDir = new File(MAIL_STORAGE_DIR + PATH_SEPARATOR + username + PATH_SEPARATOR + path);
            File dataFile = new File(mailboxDir.getAbsolutePath() + PATH_SEPARATOR + "data.txt");
            int uidNext = 1;
            
            try {
                List<String> lines = new ArrayList<>();
                boolean found = false;
                
                if (dataFile.exists()) {
                    try (BufferedReader reader = new BufferedReader(new FileReader(dataFile))) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            if (line.startsWith("UIDNext: ")) {
                                uidNext = Integer.parseInt(line.substring(9).trim());
                                lines.add("UIDNext: " + (uidNext + 1));
                                found = true;
                            } else {
                                lines.add(line);
                            }
                        }
                    }
                }
                
                if (!found) {
                    lines.add("UIDNext: " + (uidNext + 1));
                }
                
                // Write back to file
                try (FileWriter writer = new FileWriter(dataFile)) {
                    for (String line : lines) {
                        writer.write(line + "\n");
                    }
                }
            } catch (IOException | NumberFormatException e) {
                System.err.println("MAILSTOR|Error handling UIDNext for " + username + "/" + path + ": " + e.getMessage());
            }
            
            return uidNext;
        }
    }

    public int getUIDValidity(String username, String mailboxName) {
        synchronized (userLockMap.get(username)) {
            File dataFile = new File(MAIL_STORAGE_DIR + PATH_SEPARATOR + username + PATH_SEPARATOR + mailboxName + PATH_SEPARATOR + "data.txt");
            if (!dataFile.exists()) return 1;

            try (BufferedReader reader = new BufferedReader(new FileReader(dataFile))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.startsWith("UIDValidity: ")) {
                        return Integer.parseInt(line.substring(13).trim());
                    }
                }
            } catch (Exception e) {
                System.err.println("MAILSTOR|Error reading UIDValidity: " + e.getMessage());
            }
            return 1; // Fallback
        }
    }

    public boolean mailboxExists(String username, String path) {
        if (!userExists(username)) {
            return false;
        }
        synchronized (userLockMap.get(username)) {
            File mailboxDir = new File(MAIL_STORAGE_DIR + PATH_SEPARATOR + username + PATH_SEPARATOR + path);
            return mailboxDir.exists() && mailboxDir.isDirectory();
        }
    }

    public void addEmail(String username, String path, String email) throws Exception {
        if (!userExists(username)) {
            throw new Exception("User does not exist: " + username);
        }
        if (!mailboxExists(username, path)) {
            throw new Exception("Mailbox does not exist: " + path);
        }
        
        synchronized (userLockMap.get(username)) {
            int uid = getNextUID(username, path);
            File emailFile = new File(MAIL_STORAGE_DIR + PATH_SEPARATOR + username + PATH_SEPARATOR + path + PATH_SEPARATOR + uid + ".eml");
            File flagFile = new File(MAIL_STORAGE_DIR + PATH_SEPARATOR + username + PATH_SEPARATOR + path + PATH_SEPARATOR + uid + ".flags");
            
            try (FileWriter writer = new FileWriter(emailFile)) {
                writer.write(email);
                System.out.println("MAILSTOR|Added email: " + emailFile.getAbsolutePath());
                
                // Initialize flags file as empty
                try (FileWriter fw = new FileWriter(flagFile)) {
                    fw.write(""); 
                }
            } catch (IOException e) {
                System.err.println("MAILSTOR|Error writing email file: " + e.getMessage());
                throw new Exception("Failed to add email: " + e.getMessage());
            }
        }
    }

    // Helper to get the current flags of a specific message
    public String getFlags(String username, String mailboxName, int uid) {
        synchronized (userLockMap.get(username)) {
            File flagFile = new File(MAIL_STORAGE_DIR + PATH_SEPARATOR + username + PATH_SEPARATOR + mailboxName + PATH_SEPARATOR + uid + ".flags");
            if (!flagFile.exists()) return ""; // No flags set
            
            try (BufferedReader reader = new BufferedReader(new FileReader(flagFile))) {
                String line = reader.readLine();
                return line != null ? line.trim() : "";
            } catch (IOException e) {
                return "";
            }
        }
    }

    // Helper to update flags
    public boolean updateFlags(String username, String mailboxName, int uid, String operation, String flagsToHandle) {
        synchronized (userLockMap.get(username)) {
            String currentFlags = getFlags(username, mailboxName, uid);
            Set<String> flagSet = new HashSet<>(Arrays.asList(currentFlags.split(" ")));
            flagSet.remove(""); // Clean up empty entries

            // Clean input flags
            String cleanFlags = flagsToHandle.replaceAll("[()]", "");
            String[] newFlags = cleanFlags.split(" ");

            if (operation.equalsIgnoreCase("+FLAGS")) {
                // Add flags
                flagSet.addAll(Arrays.asList(newFlags));
            } else if (operation.equalsIgnoreCase("-FLAGS")) {
                // Remove flags
                for (String f : newFlags) flagSet.remove(f);
            } else if (operation.equalsIgnoreCase("FLAGS")) {
                // Replace entirely
                flagSet.clear();
                flagSet.addAll(Arrays.asList(newFlags));
            }

            // Write back to disk
            File flagFile = new File(MAIL_STORAGE_DIR + PATH_SEPARATOR + username + PATH_SEPARATOR + mailboxName + PATH_SEPARATOR + uid + ".flags");
            try (FileWriter fw = new FileWriter(flagFile)) {
                fw.write(String.join(" ", flagSet));
                return true;
            } catch (IOException e) {
                System.err.println("MAILSTOR|Error updating flags: " + e.getMessage());
                return false;
            }
        }
    }

    // Sort numerically
    private String[] listEmails(String mailboxDirPath) {
        String username = mailboxDirPath.split(String.valueOf(PATH_SEPARATOR))[1];
        if (!userExists(username)) {
            return new String[0];
        }
        synchronized (userLockMap.get(username)) {
            File mailboxDir = new File(mailboxDirPath);
            if (!mailboxDir.exists() || !mailboxDir.isDirectory()) {
                return new String[0];
            }
            String[] emails = mailboxDir.list((dir, name) -> name.endsWith(".eml"));
            if (emails == null) {
                return new String[0];
            }
            
            // Sort by Integer value
            Arrays.sort(emails, (a, b) -> {
                try {
                    int u1 = Integer.parseInt(a.replace(".eml", ""));
                    int u2 = Integer.parseInt(b.replace(".eml", ""));
                    return Integer.compare(u1, u2);
                } catch (NumberFormatException e) {
                    return a.compareTo(b);
                }
            });
            
            return emails;
        }
    }

    // This allows the Handler to tell Thunderbird the truth about what UID the message is.
    public int getRealUidAtSequence(String username, String mailboxName, int sequenceNumber) {
        synchronized (userLockMap.get(username)) {
            String mailboxDirPath = MAIL_STORAGE_DIR + PATH_SEPARATOR + username + PATH_SEPARATOR + mailboxName;
            String[] emails = listEmails(mailboxDirPath);
            
            // IMAP sequence starts at 1
            if (sequenceNumber < 1 || sequenceNumber > emails.length) {
                return -1;
            }

            String filename = emails[sequenceNumber - 1];
            try {
                return Integer.parseInt(filename.replace(".eml", ""));
            } catch (NumberFormatException e) {
                return -1;
            }
        }
    }

    public String pop3Stat(String username) {
        synchronized (userLockMap.get(username)) {
            String mailboxDirPath = MAIL_STORAGE_DIR + PATH_SEPARATOR + username + PATH_SEPARATOR + DEFAULT_MAILBOX_PATH;
            String[] emails = listEmails(mailboxDirPath);
            if (emails.length == 0) {
                return "0 0";
            }
            int emailCount = emails.length;
            long totalSize = 0;
            for (String emailFile : emails) {
                totalSize += new File(mailboxDirPath, emailFile).length();
            }
            return emailCount + " " + totalSize;
        }
    }

    public String pop3List(String username) {
        synchronized (userLockMap.get(username)) {
            String mailboxDirPath = MAIL_STORAGE_DIR + PATH_SEPARATOR + username + PATH_SEPARATOR + DEFAULT_MAILBOX_PATH;
            String[] emails = listEmails(mailboxDirPath);
            if (emails.length == 0) {
                return "";
            }
            int emailCount = emails.length;
            long totalSize = 0;
            int i = 1;
            String list = "";
            for (String emailFile : emails) {
                long fileSize = new File(mailboxDirPath, emailFile).length();
                totalSize += fileSize;
                list += i++ + " " + fileSize + "\n";            
            }
            String out = emailCount + " messages (" + totalSize + " octets)\n" + list;
            return out.trim();
        }
    }

    public String pop3Retr(String username, int messageNumber) {
        synchronized (userLockMap.get(username)) {
            String mailboxDirPath = MAIL_STORAGE_DIR + PATH_SEPARATOR + username + PATH_SEPARATOR + DEFAULT_MAILBOX_PATH;
            String[] emails = listEmails(mailboxDirPath);
            if (messageNumber < 1 || messageNumber > emails.length) {
                return ""; // Invalid message number
            }
            String emailFileName = emails[messageNumber - 1];
            File emailFile = new File(mailboxDirPath, emailFileName);

            int size = (int) emailFile.length();

            StringBuilder emailContent = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new FileReader(emailFile))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    emailContent.append(line).append("\n");
                }
            } catch (IOException e) {
                System.err.println("MAILSTOR|Error reading email file: " + e.getMessage());
                return null;
            }
            return (size + " octets\n" + emailContent.toString()).trim();
        }
    }

    public boolean pop3Dele(String username, int messageNumber) {
        synchronized (userLockMap.get(username)) {
            String mailboxDirPath = MAIL_STORAGE_DIR + PATH_SEPARATOR + username + PATH_SEPARATOR + DEFAULT_MAILBOX_PATH;
            String[] emails = listEmails(mailboxDirPath);
            if (messageNumber < 1 || messageNumber > emails.length) {
                return false;
            }
            String emailFileName = emails[messageNumber - 1];
            File emailFile = new File(mailboxDirPath, emailFileName);
            return emailFile.delete();
        }
    }

    public String pop3Uidl(String username) {
        synchronized (userLockMap.get(username)) {
            String mailboxDirPath = MAIL_STORAGE_DIR + PATH_SEPARATOR + username + PATH_SEPARATOR + DEFAULT_MAILBOX_PATH;
            String[] emails = listEmails(mailboxDirPath);
            if (emails.length == 0) {
                return "";
            }
            StringBuilder uidl = new StringBuilder();
            int i = 1;
            for (String emailFile : emails) {
                // Use the filename (without .eml) as the unique ID
                String uniqueId = emailFile.replace(".eml", ""); 
                uidl.append(i).append(" ").append(uniqueId).append("\n");
                i++;
            }
            return uidl.toString().trim();
        }
    }

    public String fetchEmailContent(String username, String mailboxName, int messageNumber) {
        synchronized (userLockMap.get(username)) {
            String mailboxDirPath = MAIL_STORAGE_DIR + PATH_SEPARATOR + username + PATH_SEPARATOR + mailboxName;
            String[] emails = listEmails(mailboxDirPath);
            
            if (messageNumber < 1 || messageNumber > emails.length) {
                return null; 
            }
        
            String emailFileName = emails[messageNumber - 1];
            File emailFile = new File(mailboxDirPath, emailFileName);

            StringBuilder emailContent = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new FileReader(emailFile))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    emailContent.append(line).append("\r\n");
                }
            } catch (IOException e) {
                System.err.println("MAILSTOR|Error reading email: " + e.getMessage());
                return null;
            }
            
            // Return just the content without extra size prefix
            return emailContent.toString();
        }
    }

    // Creates a custom mailbox for a user (returns a boolean - required for the IMAP CREATE command response)
    public boolean createMailbox(String username, String mailboxName) {
        if (!userExists(username)) return false;
        synchronized (userLockMap.get(username)) {
            File mbox = new File(MAIL_STORAGE_DIR + PATH_SEPARATOR + username + PATH_SEPARATOR + mailboxName);
            if (!mbox.exists()) {
                if (mbox.mkdirs()) {
                    // Initialize the metadata (data.txt with UIDValidity) immediately.
                    initMailboxData(username, mailboxName, getNextUIDValidity(username));
                    return true;
                }
            }
            return false;
        }
    }

    public boolean deleteMailbox(String username, String mailboxName) {
        if (!userExists(username) || mailboxName.equalsIgnoreCase("INBOX")) return false; // Protect INBOX
        synchronized (userLockMap.get(username)) {
            File mbox = new File(MAIL_STORAGE_DIR + PATH_SEPARATOR + username + PATH_SEPARATOR + mailboxName);
            
            if (mbox.exists()) {
                deleteFileOrDirectory(mbox);
                return !mbox.exists();
            }
            return false;
        }
    }

    public boolean deleteEmail(String username, String mailboxName, int uid) {
        synchronized (userLockMap.get(username)) {
            File emailFile = new File(MAIL_STORAGE_DIR + PATH_SEPARATOR + username + PATH_SEPARATOR + mailboxName + PATH_SEPARATOR + uid + ".eml");
            File flagFile = new File(MAIL_STORAGE_DIR + PATH_SEPARATOR + username + PATH_SEPARATOR + mailboxName + PATH_SEPARATOR + uid + ".flags");
            
            boolean deleted = false;
            if (emailFile.exists()) {
                deleted = emailFile.delete();
            }
            if (flagFile.exists()) {
                flagFile.delete();
            }
            return deleted;
        }
    }

    public String[] listMailboxes(String username) {
        synchronized (userLockMap.get(username)) {
            File userDir = new File(MAIL_STORAGE_DIR + PATH_SEPARATOR + username);
            List<String> mailboxList = new ArrayList<>();
            
            if (userDir.exists() && userDir.isDirectory()) {
                recurseMailboxes(userDir, "", mailboxList);
            }
            
            return mailboxList.toArray(String[]::new);
        }
    }

    // Helper method to walk the directory tree
    private void recurseMailboxes(File currentDir, String relativePath, List<String> mailboxList) {
        File[] files = currentDir.listFiles();
        if (files == null) return;

        for (File f : files) {
            if (f.isDirectory()) {
                String name = f.getName();
                // Build the full IMAP path
                String childPath = relativePath.isEmpty() ? name : relativePath + "/" + name;
                
                mailboxList.add(childPath);
                
                // Go deeper (Finds folders inside folders)
                recurseMailboxes(f, childPath, mailboxList);
            }
        }
    }

    // Get number of messages in a specific mailbox
    public int getMessageCount(String username, String mailbox) {
        synchronized (userLockMap.get(username)) {
            String path = MAIL_STORAGE_DIR + PATH_SEPARATOR + username + PATH_SEPARATOR + mailbox;
            String[] emails = listEmails(path);
            return emails.length;
        }
    }
    
    @Override
    public synchronized String toString() {
        StringBuilder sb = new StringBuilder("MailStorage:\n");
        File rootDir = new File(MAIL_STORAGE_DIR);

        String[] users = rootDir.list();
        if (users == null) {
            sb.append("  No users found.\n");
            return sb.toString();
        }

        for (String username : users) {
            sb.append(" User: ").append(username).append("\n");
            File userDir = new File(rootDir, username);
            printMailboxRecursive(sb, userDir, "  ");
        }

        return sb.toString();
    }

    private void printMailboxRecursive(StringBuilder sb, File mailboxDir, String indent) {
        String[] subdirs = mailboxDir.list((dir, name) -> new File(dir, name).isDirectory());
        if (subdirs == null) return;

        for (String sub : subdirs) {
            File subMailbox = new File(mailboxDir, sub);
            sb.append(indent).append("Mailbox: ").append(sub).append("\n");

            // fichiers .eml
            String[] emails = subMailbox.list((dir, name) -> name.endsWith(".eml"));
            if (emails != null) {
                for (String emailFile : emails) {
                    sb.append(indent).append("  Email: ").append(emailFile).append("\n");
                    File emailPath = new File(subMailbox, emailFile);

                    try (BufferedReader reader = new BufferedReader(new FileReader(emailPath))) {
                        String line;
                        StringBuilder content = new StringBuilder();
                        while ((line = reader.readLine()) != null) {
                            content.append(line).append("\n");
                        }
                        sb.append(indent)
                        .append("    Content: ")
                        .append(content.toString().replace("\n", "|"))
                        .append("\n");
                    } catch (Exception e) {
                        sb.append(indent).append("    Content: <error reading>\n");
                    }
                }
            }

            // récursion vers les sous-mailboxes
            printMailboxRecursive(sb, subMailbox, indent + "  ");
        }
    }


    public synchronized void terminate() { // Clear the mail storage
        File dir = new File(MAIL_STORAGE_DIR);
        if (!dir.exists()) {
            return;
        }
        deleteFileOrDirectory(dir);
    }
    
    private synchronized void deleteFileOrDirectory(File fileOrDir) {
        if (fileOrDir.isDirectory()) {
            for (File child : fileOrDir.listFiles()) {
                deleteFileOrDirectory(child);
            }
        }
        fileOrDir.delete();
    }
}
