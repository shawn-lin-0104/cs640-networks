# CS640: Introduction to Computer Networks

Selected projects from CS640 (Introduction to Computer Networks) at the University of Wisconsin–Madison, Spring 2025. Implemented in Java, covering network measurement, reliable transport, and IP routing.

---

## Projects

### Iperfer — Network Bandwidth Measurement Tool
`iperfer/Iperfer.java`

A Java implementation of `iperf`, a standard network benchmarking tool. Runs in client or server mode over TCP sockets:
- **Client mode:** connects to a server, sends data at full speed for a specified duration, and reports total data sent (KB) and throughput (Mbps)
- **Server mode:** listens on a port, receives data, and reports the same metrics

Used to measure real latency and throughput across multiple network topologies (results in `network-measurement/`).

**Skills:** TCP sockets, Java I/O, network performance measurement

---

### TCP over UDP — Reliable Transport Protocol
`tcp-over-udp/TCPend.java` · `tcp-over-udp/Segment.java`

A from-scratch implementation of reliable transport built on top of UDP, replicating the core mechanisms of TCP:

- **Three-way handshake** — SYN / SYN-ACK / ACK connection setup and FIN teardown
- **Sliding window flow control** — configurable window size (`-c` flag) to pipeline multiple in-flight segments
- **Dynamic timeout estimation** — EWMA-based RTT tracking matching real TCP's algorithm:
  - `ERTT = 0.875 × ERTT + 0.125 × SRTT`
  - `EDEV = 0.75 × EDEV + 0.25 × |SRTT − ERTT|`
  - `Timeout = ERTT + 4 × EDEV`
- **Retransmission** on timeout with full statistics tracking (packets sent/received, retransmissions, duplicate ACKs, checksum errors, out-of-order segments)
- **Checksum verification** for data integrity

**Skills:** UDP sockets, reliable transport, sliding window, RTT estimation, Java networking

---

### IP Router — Software Router with RIPv2
`ip-router/src/Router.java` · `ip-router/src/RIPv2.java`

A software IP router built on the Floodlight/VNet virtual network framework:

- **Packet forwarding** — receives raw Ethernet frames, parses IP headers, performs longest-prefix-match routing table lookups, and forwards packets out the correct interface
- **ARP resolution** — resolves destination MAC addresses via ARP cache and ARP request/reply
- **ICMP** — generates ICMP Time Exceeded, Destination Unreachable, and Echo Reply messages
- **RIPv2 dynamic routing** — implements the RIP routing protocol to exchange route advertisements with neighbors and maintain a live routing table

**Skills:** IP routing, ARP, ICMP, RIPv2, Ethernet frame processing, Java

---

## Tech Stack

- Java
- UDP/TCP sockets (java.net)
- Floodlight / VNet virtual network framework

## Building

```bash
# Iperfer
cd iperfer && make

# TCP endpoint
cd tcp-over-udp && make
```
