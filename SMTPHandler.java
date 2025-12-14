import java.io.*;
import java.net.*;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class SMTPHandler extends Thread {
    private final Socket clientSocket;

    private BufferedReader in;
    private PrintWriter out;

    @SuppressWarnings("unused")
    private final String domain;
    private final String fullDomain;
    private final MailStorage mailStorage;

    // Constructor
    public SMTPHandler(Socket clientSocket, String domain, MailStorage mailStorage) {
        this.clientSocket = clientSocket;
        this.domain = domain;
        // Full domain aims to turn "info.be" and "gembloux.be" given by the docker config into "info.uliege.be" and "gembloux.uliege.be" used by the mail server
        this.fullDomain = domain.contains("uliege") ? domain : domain.split("\\.")[0] + ".uliege." + domain.split("\\.")[1];

        this.mailStorage = mailStorage;

        try {
            this.in = new BufferedReader(new InputStreamReader(clientSocket.getInputStream()));
            this.out = new PrintWriter(clientSocket.getOutputStream(), true);
        } catch (IOException e) {
            System.err.println("SMTP    |Error: " + e.getMessage());
        }
    }

    // Store mail locally by calling MailStorage
    private void storeMail(String toAddr, String data) throws Exception {
        System.out.println("SMTP    |Storing email for " + toAddr);

        this.mailStorage.addEmail(toAddr, MailStorage.DEFAULT_MAILBOX_PATH, data);
        System.out.println("SMTP    |" + this.mailStorage.toString().trim().replace("\n", "\n        |"));
    }

    // Forward mail to another mail server using SMTP
    private void forwardMail(String toDomain, String fromAddr, String toAddr, String data) throws Exception {
        try {
            // Query the custom DNS client to get MX records
            DNSClient dnsClient = new DNSClient();
            List<DNSClient.MXRecord> mxRecords = dnsClient.lookupMX(toDomain);

            if (mxRecords.isEmpty()) {
                throw new IOException("No MX records found for domain " + toDomain);
            }

            // Get the highest priority mail server
            String mailServer = mxRecords.get(0).exchange;
            
            // Remove trailing dot if present (DNS returns "mail.uliege.be.")
            if (mailServer.endsWith(".")) {
                mailServer = mailServer.substring(0, mailServer.length() - 1);
            }   

            System.out.println("SMTP    |Resolved MX for " + toDomain + ": " + mailServer);
            
            // Get the IP address of the mail server
            String mailServerIp;
            if (mailServer.equals("mail." + this.fullDomain)) { // info.uliege.be MX record points to mail.uliege.be -> forward through hardcoded IP
                if (toDomain.equals("info.uliege.be")) {
                    mailServer = "mail.info.uliege.be";
                    mailServerIp = "10.0.3.7"; // Hardcoded IP in docker network for mail.info.uliege.be
                } else {
                    throw new IOException("MX record points to local domain, but target domain is unknown.");
                }
            } else {
                // Standard InetAddress is allowed for A record or extend DNSClient to support Type A.
                // For simplicity, standard resolution for the A record is usually accepted if MX was manual.
                mailServerIp = InetAddress.getByName(mailServer).getHostAddress();
            }

            System.out.println("SMTP    |Connecting to mail server...");

            // Connect to the mail server and send the email using SMTP commands
            try (Socket forwardSocket = new Socket(mailServerIp, 25);) {
                System.out.println("SMTP    |Forwarding mail to " + mailServerIp + " (mail server: " + mailServer + ")");
                System.out.flush();
                
                BufferedReader fIn = new BufferedReader(new InputStreamReader(forwardSocket.getInputStream()));
                PrintWriter fOut = new PrintWriter(forwardSocket.getOutputStream(), true);

                fIn.readLine(); // 220 Service Ready
                fOut.println("HELO mail." + this.fullDomain);
                fIn.readLine(); // 250 Greeting
                fOut.println("MAIL FROM:<" + fromAddr + ">");
                fIn.readLine(); // 250 OK
                fOut.println("RCPT TO:<" + toAddr + ">");
                fIn.readLine(); // 250 OK
                fOut.println("DATA");
                fIn.readLine(); // 354 Start mail input
                fOut.println(data);
                fOut.println(".");
                int code = Integer.parseInt(fIn.readLine().split(" ")[0]); // 250 OK (if accepted)
                fOut.println("QUIT");
                fIn.readLine(); // 221 Bye
                forwardSocket.close();
                if (code != 250) {
                    System.err.println("SMTP    |Error: Mail server " + mailServerIp + " rejected the email.");
                    throw new IOException("Mail server " + mailServerIp + " rejected the email.");
                }
                System.out.println("SMTP    |Mail successfully forwarded to " + mailServerIp);
            }
        } catch (IOException e) {
            System.err.println("SMTP    |Error: " + e.getMessage());
            throw new Exception("Failed to forward mail: " + e.getMessage());
        }
    }

    // Send response to client
    private void sendResponse(int code, String message) {
        try {
            System.out.println("SMTP    |Sending to " + clientSocket.getInetAddress() + ": " + code + " " + message);
            if (message == null || message.isEmpty()) {
                this.out.println(code);
                return;
            }
            this.out.println(code + " " + message);
        } catch (Exception e) {
            System.err.println("SMTP    |Error: " + e.getMessage());
        } finally {
            this.out.flush();
        }
    }

    @Override
    public void run() {
        try {
            System.out.println("SMTP    |Handling SMTP client at " + clientSocket.getInetAddress());

            // Send initial greeting
            sendResponse(220, "mail." + this.fullDomain + " Service Ready");

            int phase = 0;
            // 0: waiting for HELO
            // 1: waiting for MAIL FROM
            // 2: waiting for RCPT TO
            // 3: waiting for DATA

            Pattern adrPattern = Pattern.compile("<(.+?)@(.+?)>");
            String fromAddr = "";
            String toAddr = "";
            String toDomain = "";

            // Main SMTP command loop
            String line;
            while ((line = in.readLine()) != null) {
                System.out.println("SMTP    |Received from " + clientSocket.getInetAddress() + ": " + line);

                if (line.startsWith("HELO")) { // HELO hostname
                    if (phase != 0) {
                        sendResponse(503, "Bad sequence of commands");
                        continue;
                    }
                    String[] parts = line.split(" ");
                    if (parts.length != 2) {
                        sendResponse(501, "Syntax: HELO <hostname>");
                    }
                    phase = 1;
                    sendResponse(250, "mail." + this.fullDomain + " greets " + parts[1]);

                } else if (line.startsWith("QUIT")) { // QUIT
                    sendResponse(221, "Bye");
                    break;

                } else if (line.startsWith("MAIL FROM:")) { // MAIL FROM:<address>
                    if (phase != 1) {
                        sendResponse(503, "Bad sequence of commands");
                        continue;
                    }
                    Matcher m = adrPattern.matcher(line);
                    if (m.find()) {
                        fromAddr = m.group(1) + "@" + m.group(2);
                        phase = 2;
                        sendResponse(250, "OK " + fromAddr);
                    } else {
                        sendResponse(501, "Syntax: MAIL FROM:<address>");
                    }

                } else if (line.startsWith("RCPT TO:")) { // RCPT TO:<address>
                    if (phase != 2) {
                        sendResponse(503, "Bad sequence of commands");
                        continue;
                    }
                    Matcher m = adrPattern.matcher(line);
                    if (m.find()) {
                        toAddr = m.group(1) + "@" + m.group(2);
                        toDomain = m.group(2);
                        phase = 3;
                        sendResponse(250, "OK " + toAddr);
                    } else {
                        sendResponse(501, "Syntax: RCPT TO:<address>");
                    }
                    
                } else if (line.equals("DATA")) { // DATA
                    if (phase != 3) {
                        sendResponse(503, "Bad sequence of commands");
                        continue;
                    }
                    sendResponse(354, "End data with <CR><LF>.<CR><LF>");

                    // Read email data until a line with a single dot is received
                    String data = "";
                    while (true) {
                        line = in.readLine();
                        if (line == null) {
                            System.out.println("SMTP    |Connection lost while receiving data.");
                            phase = 1;
                            sendResponse(554, "Transaction failed");
                            break;
                        }
                        if (line.equals(".")) { // End of data
                            System.out.print("SMTP    |Received email data:\n        |" + data.trim().replace("\n", "\n        |"));

                            phase = 1; // Reset to waiting for MAIL FROM
                            try {
                                if (toDomain.equalsIgnoreCase(this.fullDomain)) { // Local delivery
                                    System.out.println("SMTP    |Starting local delivery to " + toAddr);
                                    storeMail(toAddr, data);
                                } else { // Forwarding
                                    System.out.println("\nSMTP    |Starting forwarding to " + toDomain);
                                    forwardMail(toDomain, fromAddr, toAddr, data);
                                }
                            } catch (Exception e) {
                                sendResponse(554, "Transaction failed");
                                break;
                            }
                            sendResponse(250, "OK Message accepted for delivery");
                            break;
                        }
                        data += line + "\n";
                    }
                }
                else { // Unknown command
                    sendResponse(500, "Command unrecognized");
                }
            }
        } catch (IOException e) {
            System.err.println("SMTP    |Error: " + e.getMessage());
        } finally {
            System.out.println("SMTP    |Session ended with " + clientSocket.getInetAddress());
            try {
                clientSocket.close();
            } catch (IOException e) {
                System.err.println("SMTP    |Error: " + e.getMessage());
            }
        }
    }
}
