import java.nio.ByteBuffer;

public class Segment {
    // Constants for our Flags (using bit shifting)
    public static final short SYN_FLAG = 1 << 2; // 0000 0100 (Decimal 4)
    public static final short ACK_FLAG = 1 << 1; // 0000 0010 (Decimal 2)
    public static final short FIN_FLAG = 1 << 0; // 0000 0001 (Decimal 1)

    // Header Fields
    public int seqNum;
    public int ackNum;
    public long timestamp;
    public int length;
    public short checksum;
    public short flags;

    // Payload
    public byte[] data;

    // Constructor for a blank segment
    public Segment() {
        this.data = new byte[0];
        this.length = 0;
    }

    /**
     * Converts this Segment object into a raw byte array for UDP transmission.
     */
    public byte[] serialize() {
        // Total size = 24 bytes of header + length of actual data
        int totalSize = 24 + this.length;
        ByteBuffer bb = ByteBuffer.allocate(totalSize);

	bb.putInt(this.seqNum);
        bb.putInt(this.ackNum);
        bb.putLong(this.timestamp);

        // Combine 29-bit length and 3-bit flags into one 32-bit integer
        int lengthAndFlags = (this.length << 3) | (this.flags & 0x7);
        bb.putInt(lengthAndFlags);

        bb.putShort((short) 0);       // 16 bits of All Zeros
        bb.putShort(this.checksum);   // 16 bit Checksum

	/*
        // Put the header fields in EXACT order
        bb.putInt(this.seqNum);       // Bytes 0-3
        bb.putInt(this.ackNum);       // Bytes 4-7
        bb.putLong(this.timestamp);   // Bytes 8-15
        bb.putInt(this.length);       // Bytes 16-19
        bb.putShort(this.checksum);   // Bytes 20-21
        bb.putShort(this.flags);      // Bytes 22-23
	*/

        // Put the payload data
        if (this.data != null && this.length > 0) {
            bb.put(this.data);
        }

        return bb.array();
    }

    /**
     * Reads a raw byte array received from UDP and converts it back to a Segment.
     */
    public static Segment deserialize(byte[] rawData) {
        ByteBuffer bb = ByteBuffer.wrap(rawData);
        Segment seg = new Segment();

	seg.seqNum = bb.getInt();
        seg.ackNum = bb.getInt();
        seg.timestamp = bb.getLong();

        // Extract the combined integer, then separate length and flags
        int lengthAndFlags = bb.getInt();
        seg.length = lengthAndFlags >>> 3; // Shift right 3 bits to get length
        seg.flags = (short) (lengthAndFlags & 0x7); // Mask to get the last 3 bits

        bb.getShort(); // Read and discard the 16 bits of All Zeros
        seg.checksum = bb.getShort();

	/*
        // Read the header fields in EXACT order
        seg.seqNum = bb.getInt();
        seg.ackNum = bb.getInt();
        seg.timestamp = bb.getLong();
        seg.length = bb.getInt();
        seg.checksum = bb.getShort();
        seg.flags = bb.getShort();
	*/

        // Read the payload data (if there is any)
        if (seg.length > 0) {
            seg.data = new byte[seg.length];
            bb.get(seg.data, 0, seg.length);
        }

        return seg;
    }

    // Helper methods for Flags
    public boolean isSyn() { return (this.flags & SYN_FLAG) != 0; }
    public boolean isAck() { return (this.flags & ACK_FLAG) != 0; }
    public boolean isFin() { return (this.flags & FIN_FLAG) != 0; }
    
    public void setSyn() { this.flags |= SYN_FLAG; }
    public void setAck() { this.flags |= ACK_FLAG; }
    public void setFin() { this.flags |= FIN_FLAG; }

    /**
     * Calculates the 16-bit One's Complement Checksum according to Appendix A.
     */
    public short computeChecksum() {
        // 1. Temporarily set the checksum to 0 for the calculation
        this.checksum = 0;

        // 2. Get the raw bytes of the entire segment (Header + Data)
        byte[] rawBytes = this.serialize();

        long sum = 0; // Use a long so we can catch overflows past 16 bits
        int length = rawBytes.length;
        int i = 0;

        // 3. Iterate through the byte array in pairs (16-bit words)
        while (length > 1) {
            // Combine two 8-bit bytes into one 16-bit integer
            int word = ((rawBytes[i] << 8) & 0xFF00) | (rawBytes[i + 1] & 0xFF);
            sum += word;

            // 4. If there's a carry bit (exceeds 16 bits), add it back to the LSB
            if ((sum & 0xFFFF0000) > 0) {
                sum &= 0xFFFF; // Keep only the bottom 16 bits
                sum += 1;      // Add the carry bit back
            }

            i += 2;
            length -= 2;
        }

        // 5. Handle the case where the data length is odd (pad with a virtual 0x00)
        if (length > 0) {
            int word = (rawBytes[i] << 8) & 0xFF00;
            sum += word;
            if ((sum & 0xFFFF0000) > 0) {
                sum &= 0xFFFF;
                sum += 1;
            }
        }

        // 6. Do a bitwise NOT (flip all bits) to get the final checksum
        return (short) (~sum & 0xFFFF);
    }
}
