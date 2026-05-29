import java.net.*; // Required for DatagramSocket, InetAddress, etc.
import java.io.*;  // Required for IOExceptions

public class TCPend {

    public static void logPacket(String action, Segment seg, long startTime) {
        // Calculate relative time in seconds with millisecond precision
        double timeSecs = (System.nanoTime() - startTime) / 1_000_000_000.0;
        
        String flags = "";
        flags += (seg.isSyn()) ? "S " : "- ";
        flags += (seg.isAck()) ? "A " : "- ";
        flags += (seg.isFin()) ? "F " : "- ";
        flags += (seg.length > 0) ? "D" : "-"; 

        // Example output: snd 34.335 S - - - 0 0 1
        System.out.printf("%s %.3f %s %d %d %d\n", 
            action, timeSecs, flags, seg.seqNum, seg.length, seg.ackNum);
    }
    
    public static long calculateTimeout(long currentNanoTime, long echoedTimestamp, boolean isFirstAck, double[] ewmaVars) {
        // ewmaVars[0] will be ERTT, ewmaVars[1] will be EDEV
        long C = currentNanoTime;
        long T = echoedTimestamp;
        long SRTT = C - T;

        if (isFirstAck) {
            ewmaVars[0] = SRTT;          // ERTT := (C - T)
            ewmaVars[1] = 0;             // EDEV := 0
        } else {
            double SDEV = Math.abs(SRTT - ewmaVars[0]);         // SDEV := |SRTT - ERTT|
            ewmaVars[0] = 0.875 * ewmaVars[0] + 0.125 * SRTT;   // ERTT := a*ERTT + (1-a)*SRTT
            ewmaVars[1] = 0.75 * ewmaVars[1] + 0.25 * SDEV;     // EDEV := b*EDEV + (1-b)*SDEV
        }

        // TO := ERTT + 4 * EDEV
        long newTimeoutNano = (long) (ewmaVars[0] + 4 * ewmaVars[1]);

        return newTimeoutNano;
    }
    
    public static void main(String[] args) {
        // Variables to hold our parsed arguments
        int localPort = -1;
        String remoteIP = null;
        int remotePort = -1;
        String fileName = null;
        int mtu = -1;
        int sws = -1;
        boolean isSender = false;
        long startupTime = System.nanoTime();

        // Simple loop to parse the command line arguments
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "-p":
                    localPort = Integer.parseInt(args[++i]);
                    break;
                case "-s":
                    remoteIP = args[++i];
                    isSender = true; // If -s is provided, we are the sender
                    break;
                case "-a":
                    remotePort = Integer.parseInt(args[++i]);
                    break;
                case "-f":
                    fileName = args[++i];
                    break;
                case "-m":
                    mtu = Integer.parseInt(args[++i]);
                    break;
                case "-c":
                    sws = Integer.parseInt(args[++i]);
                    break;
            }
        }

        // ====================================================================
        // STATISTICS VARIABLES
        // ====================================================================
        int statDataTransferred = 0;
        int statPacketsSent = 0;
        int statPacketsReceived = 0;
        int statOutOfSequence = 0;
        int statChecksumErrors = 0;
        int statRetransmissions = 0;
        int statDuplicateAcks = 0;
        
        // ====================================================================
        // SENDER LOGIC
        // ====================================================================
        if (isSender) {
            // ====================================================================
            // DYNAMIC TIMER VARIABLES (Sender Side)
            // ====================================================================
            long timeoutNano = 5_000_000_000L; // Starts arbitrarily at 5 seconds 
            double ERTT = 0;
            double EDEV = 0;
            boolean isFirstAck = true; // Used to track S=0 in the manual's formula
            
            try {
                DatagramSocket socket = new DatagramSocket(localPort);
                InetAddress receiverAddress = InetAddress.getByName(remoteIP);

                // --- 1. SEND SYN ---
                Segment synPacket = new Segment();
                synPacket.seqNum = 0;
                synPacket.setSyn();       // Turn on the SYN flag
                synPacket.timestamp = System.nanoTime();
                synPacket.checksum = synPacket.computeChecksum();

                byte[] dataToSend = synPacket.serialize();
                DatagramPacket udpPacket = new DatagramPacket(dataToSend, dataToSend.length, receiverAddress, remotePort);
                socket.send(udpPacket);
                logPacket("snd", synPacket, startupTime);

                // --- 2. WAIT FOR SYN-ACK (WITH TIMEOUT LOOP) ---
                byte[] receiveBuffer = new byte[(mtu > 0) ? mtu : 1500];
                DatagramPacket receivePacket = new DatagramPacket(receiveBuffer, receiveBuffer.length);
                
                Segment synAckSegment = null;
                boolean synAckReceived = false;
                
                socket.setSoTimeout((int)(timeoutNano / 1_000_000)); // Set timeout

                while (!synAckReceived) {
                    try {
                        socket.receive(receivePacket);

                        byte[] actualData = new byte[receivePacket.getLength()];
                        System.arraycopy(receivePacket.getData(), receivePacket.getOffset(), actualData, 0, receivePacket.getLength());

                        synAckSegment = Segment.deserialize(actualData);
                        short originalChecksum = synAckSegment.checksum;
                        logPacket("rcv", synAckSegment, startupTime);

                        if (originalChecksum == synAckSegment.computeChecksum() && synAckSegment.isSyn() && synAckSegment.isAck()) {
                            synAckReceived = true;
                        }
                    } catch (SocketTimeoutException e) {
                        // TIMER EXPIRED: Retransmit SYN
                        statRetransmissions++;
                        socket.send(udpPacket);
                        logPacket("snd", synPacket, startupTime);
                    }
                }

                if (synAckReceived) {
                    
                    // --- 3. SEND ACK ---
                    Segment ackPacket = new Segment();
                    ackPacket.seqNum = synPacket.seqNum + 1;
                    ackPacket.ackNum = synAckSegment.seqNum + 1;
                    ackPacket.setAck();
                    ackPacket.checksum = ackPacket.computeChecksum();
                    
                    byte[] ackData = ackPacket.serialize();
                    DatagramPacket ackUdpPacket = new DatagramPacket(ackData, ackData.length, receiverAddress, remotePort);
                    socket.send(ackUdpPacket);
                    logPacket("snd", ackPacket, startupTime);
            
                    // --- 4. DATA TRANSFER PHASE (SLIDING WINDOW) ---
                    File file = new File(fileName);
                    FileInputStream fis = new FileInputStream(file);

                    int maxPayloadSize = mtu - 24; // MTU minus Header size
                    byte[] fileBuffer = new byte[maxPayloadSize];
                    int currentSeqNum = ackPacket.seqNum;
                    
                    // The Sliding Window Buffer
                    java.util.LinkedList<Segment> window = new java.util.LinkedList<>();
                    boolean isEOF = false;

                    int lastAckNum = -1;
                    int duplicateAckCount = 0;

                    // Keep looping until the file is empty AND all packets are acknowledged
                    while (!isEOF || !window.isEmpty()) {

                        // 1. FILL THE WINDOW
                        while (!isEOF && window.size() < sws) {
                            int bytesRead = fis.read(fileBuffer);
                            if (bytesRead == -1) {
                                isEOF = true;
                                break;
                            }

                            Segment dataPacket = new Segment();
                            dataPacket.seqNum = currentSeqNum;
                            dataPacket.ackNum = synAckSegment.seqNum + 1;
                            dataPacket.timestamp = System.nanoTime();
                            dataPacket.length = bytesRead;
                            dataPacket.setAck();

                            dataPacket.data = new byte[bytesRead];
                            System.arraycopy(fileBuffer, 0, dataPacket.data, 0, bytesRead);

                            dataPacket.checksum = dataPacket.computeChecksum();
                            byte[] rawData = dataPacket.serialize();

                            DatagramPacket udpDataPacket = new DatagramPacket(rawData, rawData.length, receiverAddress, remotePort);
                            socket.send(udpDataPacket);
                            logPacket("snd", dataPacket, startupTime);

                            // Add to stats and window buffer
                            statDataTransferred += bytesRead;
                            statPacketsSent++;
                            window.add(dataPacket); // Save it in case we need to retransmit!
                            
                            currentSeqNum += bytesRead; 
                        }

                        // 2. WAIT FOR ACKS (For the packets currently in the window)
                        if (!window.isEmpty()) {
                            int timeoutMillis = (int) Math.max(1, timeoutNano / 1_000_000);
                            socket.setSoTimeout(timeoutMillis);

                            try {
                                byte[] ackBuffer = new byte[1500];
                                DatagramPacket ackDatagram = new DatagramPacket(ackBuffer, ackBuffer.length);
                                socket.receive(ackDatagram);

                                byte[] ackBytes = new byte[ackDatagram.getLength()];
                                System.arraycopy(ackDatagram.getData(), ackDatagram.getOffset(), ackBytes, 0, ackDatagram.getLength());
                                Segment dataAckSegment = Segment.deserialize(ackBytes);
                                logPacket("rcv", dataAckSegment, startupTime);

                                // --- FAST RETRANSMIT LOGIC ---
                                if (dataAckSegment.ackNum == lastAckNum) {
                                    statDuplicateAcks++; // Update statistics!
                                    duplicateAckCount++;

                                    if (duplicateAckCount == 3) {
                                        statRetransmissions++;
                                        Segment oldestPacket = window.getFirst(); 

                                        byte[] retryData = oldestPacket.serialize();
                                        DatagramPacket retryUdp = new DatagramPacket(retryData, retryData.length, receiverAddress, remotePort);
                                        socket.send(retryUdp);
                                        logPacket("snd", oldestPacket, startupTime);

                                        duplicateAckCount = 0;
                                    }
                                }
                                else if (dataAckSegment.ackNum > lastAckNum) {
                                    lastAckNum = dataAckSegment.ackNum;
                                    duplicateAckCount = 0;
                                }

                                // --- CUMULATIVE ACKNOWLEDGMENT LOGIC ---
                                boolean advancedWindow = false;
                                java.util.Iterator<Segment> iterator = window.iterator();
                                while (iterator.hasNext()) {
                                    Segment unackedPacket = iterator.next();
                                    
                                    if (unackedPacket.seqNum + unackedPacket.length <= dataAckSegment.ackNum) {
                                        iterator.remove(); // Slide the window!
                                        advancedWindow = true;
                                    }
                                }

                                if (advancedWindow) {
                                    double[] ewma = {ERTT, EDEV};
                                    timeoutNano = calculateTimeout(System.nanoTime(), dataAckSegment.timestamp, isFirstAck, ewma);
                                    ERTT = ewma[0];
                                    EDEV = ewma[1];
                                    isFirstAck = false;
                                }

                            } catch (SocketTimeoutException e) {
                                // --- TIMER EXPIRED! RETRANSMIT ---
                                statRetransmissions++;
                                Segment oldestPacket = window.getFirst(); 
                                
                                byte[] retryData = oldestPacket.serialize();
                                DatagramPacket retryUdp = new DatagramPacket(retryData, retryData.length, receiverAddress, remotePort);
                                socket.send(retryUdp);
                                logPacket("snd", oldestPacket, startupTime);
                            }
                        }
                    }

                    fis.close();
                    
                    // --- FILE TRANSFER COMPLETE. START TEARDOWN ---
                    // 1. Send FIN
                    Segment finPacket = new Segment();
                    finPacket.setFin();
                    finPacket.seqNum = currentSeqNum;
                    finPacket.ackNum = synAckSegment.seqNum + 1;
                    finPacket.checksum = finPacket.computeChecksum();

                    byte[] finData = finPacket.serialize();
                    DatagramPacket finUdpPacket = new DatagramPacket(finData, finData.length, receiverAddress, remotePort);
                    socket.send(finUdpPacket);
                    logPacket("snd", finPacket, startupTime);

                    // 2. Wait for FIN-ACK from Receiver (WITH TIMEOUT LOOP)
                    socket.setSoTimeout((int)(timeoutNano / 1_000_000));
                    Segment finAckSegment = null;
                    boolean finAckReceived = false;

                    while (!finAckReceived) {
                        try {
                            byte[] finAckBuffer = new byte[1500];
                            DatagramPacket finAckDatagram = new DatagramPacket(finAckBuffer, finAckBuffer.length);
                            socket.receive(finAckDatagram);
                            
                            byte[] finAckBytes = new byte[finAckDatagram.getLength()];
                            System.arraycopy(finAckDatagram.getData(), finAckDatagram.getOffset(), finAckBytes, 0, finAckDatagram.getLength());
                            
                            finAckSegment = Segment.deserialize(finAckBytes);
                            logPacket("rcv", finAckSegment, startupTime);
                            
                            if (finAckSegment.isFin() && finAckSegment.isAck()) {
                                finAckReceived = true; 
                            }
                        } catch (SocketTimeoutException e) {
                            // TIMER EXPIRED: Retransmit FIN
                            statRetransmissions++;
                            socket.send(finUdpPacket);
                            logPacket("snd", finPacket, startupTime);
                        }
                    } 

                    // 3. Send Final ACK
                    Segment finalAck = new Segment();
                    finalAck.setAck();
                    finalAck.seqNum = finAckSegment.ackNum;
                    finalAck.ackNum = finAckSegment.seqNum + 1; 
                    finalAck.checksum = finalAck.computeChecksum();

                    byte[] finalAckData = finalAck.serialize();
                    DatagramPacket finalAckUdpPacket = new DatagramPacket(finalAckData, finalAckData.length, receiverAddress, remotePort);
                    socket.send(finalAckUdpPacket);
                    logPacket("snd", finalAck, startupTime);

                    // Safe to close!
                    socket.close();
                } else {
                    // System.out.println("Error: Did not receive a valid SYN-ACK.");
                }
                
            } catch (Exception e) {
                e.printStackTrace();
            }

        // ====================================================================
        // RECEIVER LOGIC
        // ====================================================================
        } else {
            try {
                DatagramSocket socket = new DatagramSocket(localPort);
                int bufferSize = (mtu > 0) ? mtu : 1500;
                byte[] receiveBuffer = new byte[bufferSize];
                DatagramPacket receivePacket = new DatagramPacket(receiveBuffer, receiveBuffer.length);

                // --- 1. WAIT FOR SYN ---
                socket.receive(receivePacket);
                byte[] actualData = new byte[receivePacket.getLength()];
                System.arraycopy(receivePacket.getData(), receivePacket.getOffset(), actualData, 0, receivePacket.getLength());
                
                Segment receivedSegment = Segment.deserialize(actualData);
                logPacket("rcv", receivedSegment, startupTime);

                short originalChecksum = receivedSegment.checksum;
                short calculatedChecksum = receivedSegment.computeChecksum();
                
                if (originalChecksum == calculatedChecksum && receivedSegment.isSyn()) {

                    // --- 2. SEND SYN-ACK ---
                    Segment synAckPacket = new Segment();
                    synAckPacket.seqNum = 0;
                    synAckPacket.ackNum = receivedSegment.seqNum + 1; 
                    synAckPacket.setSyn();
                    synAckPacket.setAck();
                    synAckPacket.timestamp = receivedSegment.timestamp;
                    synAckPacket.checksum = synAckPacket.computeChecksum();

                    byte[] synAckData = synAckPacket.serialize();
                    DatagramPacket synAckUdpPacket = new DatagramPacket(synAckData, synAckData.length, receivePacket.getAddress(), receivePacket.getPort());
                    socket.send(synAckUdpPacket);
                    logPacket("snd", synAckPacket, startupTime);

                    // --- 3. DATA TRANSFER PHASE ---
                    FileOutputStream fos = new FileOutputStream(fileName);
                    int expectedSeqNum = receivedSegment.seqNum + 1; 
        
                    // --- THE OUT-OF-ORDER BUFFER ---
                    java.util.HashMap<Integer, Segment> outOfOrderBuffer = new java.util.HashMap<>();

                    while (true) {
                        socket.receive(receivePacket);
                        byte[] inData = new byte[receivePacket.getLength()];
                        System.arraycopy(receivePacket.getData(), receivePacket.getOffset(), inData, 0, receivePacket.getLength());
                        
                        Segment dataSeg = Segment.deserialize(inData);
                        logPacket("rcv", dataSeg, startupTime);

                        // --- CHECK CHECKSUM ---
                        if (dataSeg.checksum != dataSeg.computeChecksum()) {
                            statChecksumErrors++;
                            continue; // Drop the corrupted packet
                        }

                        // --- DUPLICATE SYN HANDLER (If SYN-ACK was dropped) ---
                        if (dataSeg.isSyn() && !dataSeg.isAck()) {
                            socket.send(synAckUdpPacket);
                            logPacket("snd", synAckPacket, startupTime);
                            continue;
                        }

                        // Catch FIN packet to gracefully exit
                        if (dataSeg.isFin()) {
                            // 1. Send FIN-ACK
                            Segment finAck = new Segment();
                            finAck.setFin();
                            finAck.setAck();
                            finAck.seqNum = synAckPacket.seqNum + 1; 
                            finAck.ackNum = dataSeg.seqNum + 1;      
                            finAck.checksum = finAck.computeChecksum();
                                
                            byte[] finAckBytes = finAck.serialize();
                            DatagramPacket finAckUdp = new DatagramPacket(finAckBytes, finAckBytes.length, receivePacket.getAddress(), receivePacket.getPort());
                            socket.send(finAckUdp);
                            logPacket("snd", finAck, startupTime);
                                
                            // 2. Wait for Final ACK (WITH OPTIONAL RETRANSMIT)
                            socket.setSoTimeout(5000); // Wait 5 seconds for final ACK
                            try {
                                socket.receive(receivePacket); 
                                byte[] finalAckData = new byte[receivePacket.getLength()];
                                System.arraycopy(receivePacket.getData(), receivePacket.getOffset(), finalAckData, 0, receivePacket.getLength());
                                    
                                Segment finalAckSeg = Segment.deserialize(finalAckData);
                                logPacket("rcv", finalAckSeg, startupTime);
                            } catch (SocketTimeoutException e) {
                                // If the final ACK drops, we just exit. The sender will close eventually.
                            }

                            // Clean up and break the infinite loop!
                            fos.close(); 
                            break; 
                        }

                        if (dataSeg.length > 0){
                            statPacketsReceived++;
                            if (dataSeg.seqNum == expectedSeqNum){
                                // IN-SEQUENCE PACKET
                                fos.write(dataSeg.data); 
                                expectedSeqNum += dataSeg.length; 
                                statDataTransferred += dataSeg.length;
                                
                                // CHECK THE BUFFER: Did the next packets arrive early?
                                while (outOfOrderBuffer.containsKey(expectedSeqNum)) {
                                    Segment bufferedSeg = outOfOrderBuffer.get(expectedSeqNum);
                                    fos.write(bufferedSeg.data);
                                    expectedSeqNum += bufferedSeg.length;
                                    statDataTransferred += bufferedSeg.length;
                                    outOfOrderBuffer.remove(bufferedSeg.seqNum); 
                                }
                            } else if (dataSeg.seqNum > expectedSeqNum) {
                                // OUT-OF-SEQUENCE PACKET
                                if (!outOfOrderBuffer.containsKey(dataSeg.seqNum)) {
                                    outOfOrderBuffer.put(dataSeg.seqNum, dataSeg);
                                    statOutOfSequence++;
                                }
                            } 

                            // --- ALWAYS SEND AN ACK ---
                            Segment dataAck = new Segment();
                            dataAck.seqNum = synAckPacket.seqNum + 1;
                            dataAck.ackNum = expectedSeqNum;
                            dataAck.timestamp = dataSeg.timestamp;    
                            dataAck.setAck();
                            dataAck.checksum = dataAck.computeChecksum();
                            
                            byte[] ackBytes = dataAck.serialize();
                            DatagramPacket ackUdp = new DatagramPacket(ackBytes, ackBytes.length, receivePacket.getAddress(), receivePacket.getPort());
                            socket.send(ackUdp);
                            logPacket("snd", dataAck, startupTime);
                        }    
                    }
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        } 
    
        if(isSender){
            System.out.printf("%dbytes %d %d %d %d %d\n", statDataTransferred, statPacketsSent, statOutOfSequence, statChecksumErrors, statRetransmissions, statDuplicateAcks);
        }
        else{
            System.out.printf("%dbytes %d %d %d %d %d\n", statDataTransferred, statPacketsReceived, statOutOfSequence, statChecksumErrors, statRetransmissions, statDuplicateAcks);
        }
    }
}
