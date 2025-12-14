import java.io.*;
import java.net.*;
import java.util.concurrent.*;

public class MailServer {
    private final String domain;
    private final int maxThreads;
    private final ExecutorService threadPool;

    private ServerSocket SMTPSocket;
    private ServerSocket POP3Socket;
    private ServerSocket IMAPSocket;

    private final MailStorage mailStorage;

    public MailServer(String domain, int maxThreads) {
        // Initializing server parameters
        this.domain = domain;
        this.maxThreads = maxThreads;
        this.mailStorage = new MailStorage();
        
        // Loading users and passwords from users.txt
        File usersFile = new File("users.txt");
        if (usersFile.exists()) {
            try (BufferedReader br = new BufferedReader(new FileReader(usersFile))) {
                String line;
                String fulldomain = this.domain.contains("uliege") ? this.domain : this.domain.split("\\.")[0] + ".uliege." + this.domain.split("\\.")[1];
                while ((line = br.readLine()) != null) {
                    String[] parts = line.split(" ");
                    if (parts.length == 2) {
                        String username = parts[0].trim();
                        String password = parts[1].trim();
                        if (username.split("@")[1].equals(fulldomain)) {
                            this.mailStorage.addUser(username, password);
                        }
                    }
                }
            } catch (IOException e) {
                System.err.println("Error reading users.txt: " + e.getMessage());
            }
        } else {
            System.out.println("Warning: users.txt file not found. No users loaded.");
        }

        // Setting up welcoming sockets with 100ms timeout
        try {
            this.SMTPSocket = new ServerSocket(25);
            this.SMTPSocket.setSoTimeout(100);

            this.POP3Socket = new ServerSocket(110);
            this.POP3Socket.setSoTimeout(100);
            
            this.IMAPSocket = new ServerSocket(143);
            this.IMAPSocket.setSoTimeout(100);
        } catch (IOException e) {
            System.err.println("Error: " + e.getMessage());
        }

        // Init threadpool
        this.threadPool = Executors.newFixedThreadPool(this.maxThreads);
    }

    @SuppressWarnings("UseSpecificCatch")
    public static void main(String[] args) {
        System.out.println("Starting Mail Server...");

        // Initializing
        MailServer server = new MailServer(args[0], Integer.parseInt(args[1]));
        System.out.println("Mail server for domain: " + server.domain);
        System.out.println(server.mailStorage);

        // Accepting connections
        try {
            while (true) {
                try { // SMTP
                    Socket smtpClient = server.SMTPSocket.accept();
                    System.out.println("Accepted SMTP connection from " + smtpClient.getInetAddress());
                    
                    SMTPHandler smtpHandler = new SMTPHandler(smtpClient, server.domain, server.mailStorage);
                    server.threadPool.execute(smtpHandler);
                } catch (SocketTimeoutException e) {
                    // pass
                } catch (IOException e) {
                    System.err.println("Error: " + e.getMessage());
                }

                try { // POP3
                    Socket pop3Client = server.POP3Socket.accept();
                    System.out.println("Accepted POP3 connection from " + pop3Client.getInetAddress());
                    
                    POP3Handler pop3Handler = new POP3Handler(pop3Client, server.domain, server.mailStorage);
                    server.threadPool.execute(pop3Handler);
                } catch (SocketTimeoutException e) {
                    // pass
                } catch (IOException e) {
                    System.err.println("Error: " + e.getMessage());
                }

                try { // IMAP
                    Socket imapClient = server.IMAPSocket.accept();
                    System.out.println("Accepted IMAP connection from " + imapClient.getInetAddress());
                    
                    IMAPHandler imapHandler = new IMAPHandler(imapClient, server.domain, server.mailStorage);
                    server.threadPool.execute(imapHandler);
                } catch (SocketTimeoutException e) {
                    // pass
                } catch (IOException e) {
                    System.err.println("Error: " + e.getMessage());
                }
            }
        } catch (Exception e) {
            System.err.println("Error: " + e.getMessage());
        } finally {
            try {
                server.SMTPSocket.close();
                server.POP3Socket.close();
                server.IMAPSocket.close();

                server.threadPool.shutdown();
            } catch (IOException e) {
                System.err.println("Error: " + e.getMessage());
            }
            System.out.println("Mail Server stopped.");
        }
    }
}