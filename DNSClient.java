import java.io.*;
import java.net.*;
import java.util.*;

public class DNSClient {
    private static final int DNS_SERVER_PORT = 53;
    private static final int TIMEOUT_MS = 2000;
    
    // DNS Record Types
    private static final int TYPE_A = 1;
    private static final int TYPE_MX = 15;

    // Helper class to hold result
    public static class MXRecord implements Comparable<MXRecord> {
        int preference;
        String exchange;

        public MXRecord(int preference, String exchange) {
            this.preference = preference;
            this.exchange = exchange;
        }

        @Override
        public int compareTo(MXRecord o) {
            return Integer.compare(this.preference, o.preference);
        }
    }

    // Main method to perform the lookup
    public List<MXRecord> lookupMX(String domain) throws IOException {
        // Find the DNS server IP from the system configuration
        InetAddress dnsServer = getSystemDNSServer();
        System.out.println("DNSCLIENT|Using DNS Server: " + dnsServer.getHostAddress());

        // Prepare the Query Packet (Header + Question)
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(baos);

        // Header (12 bytes)
        dos.writeShort(0x1234); // Transaction ID (Random)
        dos.writeShort(0x0100); // Flags: Standard Query, Recursion Desired
        dos.writeShort(0x0001); // Questions: 1
        dos.writeShort(0x0000); // Answer RRs: 0
        dos.writeShort(0x0000); // Authority RRs: 0
        dos.writeShort(0x0000); // Additional RRs: 0

        // Question Section
        writeDomainName(dos, domain);
        dos.writeShort(TYPE_MX); // Type: MX
        dos.writeShort(0x0001);  // Class: IN (Internet)

        byte[] requestData = baos.toByteArray();

        // Send UDP Packet
        DatagramSocket socket = new DatagramSocket();
        socket.setSoTimeout(TIMEOUT_MS);
        
        DatagramPacket sendPacket = new DatagramPacket(requestData, requestData.length, dnsServer, DNS_SERVER_PORT);
        socket.send(sendPacket);

        // Receive UDP Response
        byte[] buffer = new byte[1024]; // Standard DNS limit is 512, but we allow more for safety
        DatagramPacket receivePacket = new DatagramPacket(buffer, buffer.length);
        socket.receive(receivePacket);
        socket.close();

        byte[] responseData = receivePacket.getData();

        // Parse the Response
        return parseMXResponse(responseData);
    }

    private InetAddress getSystemDNSServer() throws IOException {
        File f = new File("/etc/resolv.conf");
        if (f.exists() && f.canRead()) {
            try (BufferedReader br = new BufferedReader(new FileReader(f))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (line.startsWith("nameserver")) {
                        String ip = line.split("\\s+")[1];
                        System.out.println("DNSCLIENT|Using System DNS: " + ip);
                        return InetAddress.getByName(ip);
                    }
                }
            }
        }
        // Fatal erro if the config is missing.
        throw new IOException("Could not determine system DNS server from /etc/resolv.conf");
    }

    private void writeDomainName(DataOutputStream dos, String domain) throws IOException {
        // Format: "domain.com" -> [5]domain[3]com[0]
        for (String label : domain.split("\\.")) {
            byte[] bytes = label.getBytes("UTF-8");
            dos.writeByte(bytes.length);
            dos.write(bytes);
        }
        dos.writeByte(0); // Null terminator
    }

    // Parses the binary response packet to extract MX records
   private List<MXRecord> parseMXResponse(byte[] data) throws IOException {
        DataInputStream dis = new DataInputStream(new ByteArrayInputStream(data));
        List<MXRecord> records = new ArrayList<>();

        // Read Header counts
        dis.readUnsignedShort(); // ID
        dis.readUnsignedShort(); // Flags
        int qCount = dis.readUnsignedShort(); // Questions Count
        int ansCount = dis.readUnsignedShort(); // Answers Count
        dis.readUnsignedShort(); // Authority RRs
        dis.readUnsignedShort(); // Additional RRs

        // Skip Question Section
        for (int i = 0; i < qCount; i++) {
            readNameFromStream(dis); // Skips the domain name
            dis.readUnsignedShort(); // Type
            dis.readUnsignedShort(); // Class
        }

        // Parse Answers
        for (int i = 0; i < ansCount; i++) {
            readNameFromStream(dis); // Skip the name pointer/field

            int type = dis.readUnsignedShort(); // Read Record Type
            dis.readUnsignedShort(); // Skip Class
            dis.readInt(); // Skip TTL
            int rdLength = dis.readUnsignedShort(); // Data length

            if (type == TYPE_MX) {
                int preference = dis.readUnsignedShort();
                
                // // Get current position in the raw byte array for pointer parsing
                int currentPos = data.length - dis.available();
                
                String exchange = parseDomainName(data, currentPos);
                
                // Advance stream past the RDATA that was just manually parsed
                dis.skipBytes(rdLength - 2); // -2 because the preference has already been read (2 bytes)
                
                records.add(new MXRecord(preference, exchange));
            } else {
                // If not an MX, skip the data.
                dis.skipBytes(rdLength); 
            }
        }
        
        Collections.sort(records);
        return records;
    }

    // Reads a domain name from the DataInputStream, handling pointers, solely to advance the stream position.
    private void readNameFromStream(DataInputStream dis) throws IOException {
        while (true) {
            int length = dis.readUnsignedByte();
            if (length == 0) break;
            if ((length & 0xC0) == 0xC0) { // Compression pointer (two bytes)
                dis.readByte(); // Skip the second byte of the pointer
                break;
            }
            dis.skipBytes(length);
        }
    }

    // Handles DNS name decompression (following pointers 0xC0)
    private String parseDomainName(byte[] fullData, int offset) {
        StringBuilder sb = new StringBuilder();
        int idx = offset;
        boolean first = true;
        boolean jumped = false; // To avoid infinite loops

        while (true) {
            int len = fullData[idx] & 0xFF;
            if (len == 0) break;

            if ((len & 0xC0) == 0xC0) { // Compression pointer
                int b2 = fullData[idx + 1] & 0xFF;
                int newOffset = ((len & 0x3F) << 8) | b2;
                idx = newOffset;
                jumped = true;
            } else {
                idx++;
                if (!first) sb.append(".");
                for (int i = 0; i < len; i++) {
                    sb.append((char) fullData[idx + i]);
                }
                idx += len;
                first = false;
            }
            if (jumped) {
                // The loop continues from the new index until the name is fully parsed.            
            }
        }
        return sb.toString();
    }
}