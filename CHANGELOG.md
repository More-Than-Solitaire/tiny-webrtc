# Changelog

## 0.1.1 (2026-12-23)

- `close()` sends everything given to `send` first, for up to 30 seconds. In 0.1.0, closing right after sending could lose
  the last message, and most of a large send.
- `send` returns false when 16 MB is waiting to go out. In 0.1.0, the web view closed the connection.
- `createOffer` and `acceptOffer` wait for at least one ICE candidate, however long it takes. In 0.1.0, a slow device could return a
  description without any, which the other side can't reach.
- `ChannelConfig` refuses a label or a protocol over 65,535 bytes, which WebRTC can't send.
- `maxMessageSize` follows the other side's SDP in old web views too.
- Tests from web-platform-tests and WebRTC, written again for this library.

## 0.1.0 (2026-12-23)

The first version: one data channel per connection, offering or answering, with text and binary messages, on Android and iOS.
