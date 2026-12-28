# Architecture
```mermaid
flowchart TD
  UI[MainActivity] --> A[AudioLink: retry, ACK]
  A --> P[Pairing: ECDH, AES-GCM]
  A --> C[Packet: CRC32] --> G[ggwave JNI] --> S[Speaker / mic]
  UI --> W[WifiLink: Wi-Fi Direct] --> F[FileTransfer: AES-GCM, resume, SHA-256]
```
```mermaid
sequenceDiagram
  participant A
  participant B
  A->>B: HELLO, public key (sound)
  B->>A: REPLY, public key (sound)
  Note over A,B: Users compare the code and confirm
  A->>B: TEXT, encrypted (sound)
  B->>A: ACK (sound)
  Note over A,B: Group name and password derived from the shared key
  B->>A: challenge (Wi-Fi Direct)
  A->>B: name, size, SHA-256
  B->>A: resume offset
  A->>B: 64 KB chunks
  B->>A: OK or BAD
```
Packet: version(1) type(1) device(4) session(2) seq(2) payload(0-126) crc32(4).
Timeouts: pairing 14 s, text 7 s, 3 tries. File socket 20 s, port 8765, receiver is group owner (192.168.49.1).

## Decisions
- ggwave: ready-made tones with error correction. Low speed, so used for pairing and short text.
- Wi-Fi Direct: no router needed. TCP gives ordering and retransmission.
- Code comparison: protects against a device in the middle, only if users really compare.
