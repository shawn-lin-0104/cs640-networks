import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;

public class Iperfer {

    public static void main(String[] args) {
        // Ensure we have at least one argument
        if (args.length == 0) {
            System.out.println("Error: missing or additional arguments");
            System.exit(1);
        }

        // Determine mode based on first argument
        if (args[0].equals("-c")) {
            runClientMode(args);
        } else if (args[0].equals("-s")) {
            runServerMode(args);
        } else {
            System.out.println("Error: missing or additional arguments");
            System.exit(1);
        }
    }

    private static void runClientMode(String[] args) {
        // Expected args: -c -h <host> -p <port> -t <time>
        // Length must be exactly 7
        if (args.length != 7) {
            System.out.println("Error: missing or additional arguments");
            System.exit(1);
        }

        // We assume parameters are passed in the specific order per instructions
        if (!args[1].equals("-h") || !args[3].equals("-p") || !args[5].equals("-t")) {
            System.out.println("Error: missing or additional arguments");
            System.exit(1);
        }

        String host = args[2];
        int port = 0;
        double time = 0.0;

        try {
            port = Integer.parseInt(args[4]);
            time = Double.parseDouble(args[6]);
        } catch (NumberFormatException e) {
            System.out.println("Error: missing or additional arguments");
            System.exit(1);
        }

        if (port < 1024 || port > 65535) {
            System.out.println("Error: port number must be in the range 1024 to 65535");
            System.exit(1);
        }

        try (Socket socket = new Socket(host, port);
             OutputStream out = socket.getOutputStream()) {

            byte[] dataChunk = new byte[1000];
            // Java byte arrays initialize to 0 by default, so no need to fill manually.
            
            long totalBytesSent = 0;
            long startTime = System.currentTimeMillis();
            long endTime = startTime + (long)(time * 1000);

            // Send data as quickly as possible for the specified time
            while (System.currentTimeMillis() < endTime) {
                out.write(dataChunk);
                totalBytesSent += 1000;
            }

            // Calculations
            // 1 KB = 1000 bytes
            long totalKB = totalBytesSent / 1000;
            
            // Rate in Mbps = (Total bits) / (Total seconds * 10^6)
            // Total bits = totalBytesSent * 8
            // We use the configured time argument for the calculation in client mode
            double rateMbps = (totalBytesSent * 8.0) / (1000000.0 * time);

            System.out.printf("sent=%d KB rate=%.3f Mbps%n", totalKB, rateMbps);

        } catch (IOException e) {
            System.err.println("Error: Unable to connect or send data: " + e.getMessage());
            System.exit(1);
        }
    }

    private static void runServerMode(String[] args) {
        // Expected args: -s -p <port>
        // Length must be exactly 3
        if (args.length != 3) {
            System.out.println("Error: missing or additional arguments");
            System.exit(1);
        }

        if (!args[1].equals("-p")) {
            System.out.println("Error: missing or additional arguments");
            System.exit(1);
        }

        int port = 0;
        try {
            port = Integer.parseInt(args[2]);
        } catch (NumberFormatException e) {
            System.out.println("Error: missing or additional arguments");
            System.exit(1);
        }

        if (port < 1024 || port > 65535) {
            System.out.println("Error: port number must be in the range 1024 to 65535");
            System.exit(1);
        }

        try (ServerSocket serverSocket = new ServerSocket(port);
             Socket clientSocket = serverSocket.accept();
             InputStream in = clientSocket.getInputStream()) {

            byte[] buffer = new byte[1000];
            long totalBytesReceived = 0;
            int bytesRead;

            // Read the first chunk to establish the start time
            // We must start timing *after* the first byte/chunk is received to 
            // accurately measure the transfer window, excluding connection latency.
            bytesRead = in.read(buffer);
            
            if (bytesRead == -1) {
                // Connection closed immediately without data
                System.out.println("received=0 KB rate=0.000 Mbps");
                return;
            }

            long startTime = System.currentTimeMillis();
            totalBytesReceived += bytesRead;

            // Continue reading until client closes connection
            while ((bytesRead = in.read(buffer)) != -1) {
                totalBytesReceived += bytesRead;
            }

            long endTime = System.currentTimeMillis();
            
            // Calculations
            double durationSeconds = (endTime - startTime) / 1000.0;
            long totalKB = totalBytesReceived / 1000;
            
            // Avoid division by zero if transfer was instantaneous
            double rateMbps = 0.0;
            if (durationSeconds > 0) {
                rateMbps = (totalBytesReceived * 8.0) / (1000000.0 * durationSeconds);
            }

            System.out.printf("received=%d KB rate=%.3f Mbps%n", totalKB, rateMbps);

        } catch (IOException e) {
            System.err.println("Error: Server exception: " + e.getMessage());
            System.exit(1);
        }
    }
}
