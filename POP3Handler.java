import java.io.*;
import java.net.*;
import java.util.*;

public class POP3Handler extends Thread {
    private Socket clientSocket;

    private BufferedReader in;
    private PrintWriter out;

    @SuppressWarnings("unused")
    private final String domain;
    @SuppressWarnings("unused")
    private final String fullDomain;
    private final MailStorage mailStorage;

    // Constructor
    public POP3Handler(Socket clientSocket, String domain, MailStorage mailStorage) {
        this.clientSocket = clientSocket;
        this.domain = domain;
        // Full domain aims to turn "info.be" and "gembloux.be" given by the docker config into "info.uliege.be" and "gembloux.uliege.be" used by the mail server
        this.fullDomain = domain.contains("uliege") ? domain : domain.split("\\.")[0] + ".uliege." + domain.split("\\.")[1];

        this.mailStorage = mailStorage;

        try {
            this.in = new BufferedReader(new InputStreamReader(clientSocket.getInputStream()));
            this.out = new PrintWriter(clientSocket.getOutputStream(), true);
        } catch (IOException e) {
            System.err.println("Error: " + e.getMessage());
        }
    }

    // Send response to client
    private void sendResponse(boolean success, String message) {
        try {
            String response = (success ? "+OK " : "-ERR ") + message;
            System.out.println("POP3    |Sending to " + clientSocket.getInetAddress() + ": " + response);
            this.out.print(response + "\r\n");
        } catch (Exception e) {
            System.err.println("POP3    |Error: " + e.getMessage());
        } finally {
            this.out.flush(); // Ensure it is sent immediately
        }
    }

    @Override
    public void run() {
        try {
            System.out.println("POP3    |Handling POP3 client at " + clientSocket.getInetAddress());

            // Send initial greeting
            sendResponse(true, "POP3 Server ready");

            int phase = 0; // Awaiting USER
            // 0: AUTH user, 1: AUTH pass, 2: TRANSACTION

            String username = "";
            String password;

            int[] toDelete = new int[0];

            // Main POP3 command loop
            String line;
            while ((line = in.readLine()) != null) {
                System.out.println("POP3    |Received from " + clientSocket.getInetAddress() + ": " + line);

                if (line.equalsIgnoreCase("QUIT")) { // QUIT
                    sendResponse(true, "Goodbye");

                    // Sort then delete in reverse to avoid messing up message numbers
                    Arrays.sort(toDelete);
                    for (int i = toDelete.length - 1; i >= 0; i--) {
                        mailStorage.pop3Dele(username, toDelete[i]);
                    }
                    break;
                }
                if (line.startsWith("USER ")) { // USER
                    switch (phase) {
                        case 0 -> {
                            username = line.substring(5).trim();
                            if (mailStorage.userExists(username)) {
                                username = line.substring(5).trim();
                                phase = 1; // Awaiting PASS
                                sendResponse(true, "");
                            } else {
                                sendResponse(false, "User not found");
                            }
                        }
                        case 1 -> {
                            sendResponse(false, "Invalid command, expecting PASS");
                        }
                        case 2 -> {
                            sendResponse(false, "Already authenticated");
                        }
                    }
                } else if (line.startsWith("PASS ")) { // PASS
                    switch (phase) {
                        case 0 -> {
                            sendResponse(false, "Invalid command, expecting USER");
                        }
                        case 1 -> {
                            password = line.substring(5).trim();
                            if (mailStorage.validateUser(username, password)) {
                                phase = 2; // Awaiting TRANSACTION commands
                                sendResponse(true, "");
                            } else {
                                sendResponse(false, "Invalid password");
                            }
                        }
                        case 2 -> {
                            sendResponse(false, "Already authenticated");
                        }
                    }
                } else if (line.startsWith("STAT")) { // STAT
                    if (phase != 2) {
                        sendResponse(false, "Not authenticated");
                        continue;
                    }
                    sendResponse(true, mailStorage.pop3Stat(username));
                } else if (line.startsWith("LIST")) { // LIST
                    if (phase != 2) {
                        sendResponse(false, "Not authenticated");
                        continue;
                    }

                    // Get raw data from storage
                    String listData = mailStorage.pop3List(username);

                    // Split the first line (status) from the rest (the list)
                    String[] parts = listData.split("\n", 2);
                    String statusHeader = parts[0];
                    String messageList = (parts.length > 1) ? parts[1] : "";

                    // Send the +OK Status Line
                    out.print("+OK " + statusHeader + "\r\n");

                    if (!messageList.isEmpty()) {
                        String networkFormattedList = messageList.replace("\n", "\r\n");
                        out.print(networkFormattedList);
                        
                        // Ensure the last item ends with a new line before the dot
                        if (!networkFormattedList.endsWith("\r\n")) {
                            out.print("\r\n");
                        }
                    }

                    // Send the Termination Dot
                    out.print(".\r\n");
                    out.flush(); // FORCE sending now
                } else if (line.startsWith("RETR ")) { // RETR
                    if (phase != 2) {
                        sendResponse(false, "Not authenticated");
                        continue;
                    }
                    
                    try {
                        int msgNum = Integer.parseInt(line.substring(5).trim());
                        String fullData = mailStorage.pop3Retr(username, msgNum);

                        if (fullData == null) {
                            sendResponse(false, "Message not found");
                            continue;
                        }

                        // Split the first line (status) from the email content
                        String[] parts = fullData.split("\n", 2);
                        String sizeInfo = parts[0];
                        String emailContent = (parts.length > 1) ? parts[1] : "";

                        out.print("+OK " + sizeInfo + "\r\n");

                        if (!emailContent.isEmpty()) {
                            String networkContent = emailContent.replace("\n", "\r\n");
                            
                            // Handle "Byte Stuffing" (Edge case: if a line starts with ".", double it)
                            out.print(networkContent);

                            if (!networkContent.endsWith("\r\n")) {
                                out.print("\r\n");
                            }
                        }

                        // Send Termination Dot
                        out.print(".\r\n");
                        out.flush();

                    } catch (NumberFormatException e) {
                        sendResponse(false, "Invalid message number");
                    }
                } else if (line.startsWith("DELE ")) { // DELE
                    if (phase != 2) {
                        sendResponse(false, "Not authenticated");
                        continue;
                    }
                    int msgNum = Integer.parseInt(line.substring(5).trim());
                    toDelete = Arrays.copyOf(toDelete, toDelete.length + 1);
                    toDelete[toDelete.length - 1] = msgNum;
                    sendResponse(true, "Message marked for deletion");
                } else if (line.startsWith("UIDL")) { // UIDL
                    if (phase != 2) {
                        sendResponse(false, "Not authenticated");
                        continue;
                    }
                    String uidlData = mailStorage.pop3Uidl(username);
                    // Print the header
                    out.print("+OK\r\n"); 
                    
                    // Print the list
                    if (!uidlData.isEmpty()) {
                        String networkFormatted = uidlData.replace("\n", "\r\n");
                        out.print(networkFormatted);
                        if (!networkFormatted.endsWith("\r\n")) {
                            out.print("\r\n");
                        }
                    }
                    // Print the termination dot
                    out.print(".\r\n");
                    out.flush();
                } else { // Unknown command
                    sendResponse(false, "Unknown command");
                }
            }
        } catch (IOException e) {
            System.err.println("POP3    |Error: " + e.getMessage());
        } finally {
            try {
                clientSocket.close();
            } catch (IOException e) {
                System.err.println("POP3    |Error: " + e.getMessage());
            } finally {
                System.out.println("POP3    |Session ended with " + clientSocket.getInetAddress());
            }
        }
    }
}