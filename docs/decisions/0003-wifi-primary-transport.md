# ADR 0003 — Wi-Fi as the primary Vehicle Node transport

**Status: accepted in the project discussion on 2026-12-14; implementation pending.**

This decision supersedes the earlier preference for Bluetooth Classic SPP as the primary host transport in ADR 0001 and the initial architecture notes. CAN FD remains a required capability if Vehicle Node is built, as recorded in ADR 0002. Hardware revisions and the proposed board/pin-map changes are separate decisions.

## Decision

1. Use local **Wi-Fi as the primary connection** for live telemetry, device status and downloading completed recordings.
2. Implement **SoftAP first**. The device creates a password-protected local network that a laptop can join without a router or Internet access.
3. Add **station mode (STA)** for a saved home or workshop network, device discovery and subsequent synchronization. Keep a manual address option.
4. Keep **Bluetooth Classic SPP as an additional transport** for live viewing and diagnostics. Choose one primary active radio transport in the initial implementation.
5. Keep **microSD as the authoritative recording**. A slow or disconnected wireless client must not block acquisition or the SD writer. Use a separate bounded preview queue and report preview drops separately from source/storage loss.
6. Connect the device to the **local Java backend of Race Logger URN**. The existing browser UI remains a client of that backend.
7. Use **WebSocket over TCP for live telemetry** and **HTTP for status, session enumeration and file downloads**. Endpoint details are not yet a committed protocol.
8. Download **closed recordings after acquisition has stopped** in the first version. Add recording identifiers, length/checksum verification and explicitly implemented resume support. Prevent duplicate imports.
9. Build the user-facing exchange ZIP on the PC after import. A ZIP export must contain the data and metadata needed to interpret the recording.

## Timing and throughput

Timestamp acquisition on the device. Host arrival time must not replace the source timestamp. Batching preview messages does not require reducing the original IMU sample rate.

No sustained radio, SD or CAN FD throughput has been measured on the proposed hardware. Neither Wi-Fi nor Bluetooth is assumed to carry an arbitrary full-load CAN FD bus without loss. Preserve the full local capture where feasible and expose measured loss counters.

## Radio coexistence

Original ESP32 shares one RF path between Wi-Fi and Bluetooth. Espressif documents time-division coexistence and marks connected SoftAP plus Bluetooth scenarios as having unstable performance. Do not treat the two transports as independent capacity or promise seamless automatic failover in the initial version.

## Current implementation

At the time of this decision, firmware/src/main.cpp only starts Bluetooth Classic SPP as URN-VEHICLE-NODE and emits one heartbeat per second over USB and SPP. GNSS, IMU, CAN, SD capture, Wi-Fi, file transfer and desktop device integration are not implemented or validated on hardware.

This decision records how an implemented node will communicate. It does not by itself establish the need to build hardware rather than use an existing recording source. Evaluation of RaceChrono and a possible export importer is a separate product-scope question.

## References

- ESP32 Wi-Fi modes: https://docs.espressif.com/projects/esp-idf/en/latest/esp32/api-reference/network/esp_wifi.html
- ESP32 radio coexistence: https://docs.espressif.com/projects/esp-idf/en/latest/esp32/api-guides/coexist.html
- HTTP and WebSocket server: https://docs.espressif.com/projects/esp-idf/en/stable/esp32/api-reference/protocols/esp_http_server.html
- SD-backed file server example: https://github.com/espressif/esp-idf/tree/master/examples/protocols/http_server/file_serving
- Bluetooth SPP: https://docs.espressif.com/projects/esp-idf/en/stable/esp32/api-reference/bluetooth/esp_spp.html
