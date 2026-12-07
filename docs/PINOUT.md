# Pinout status — candidate hardware only

Target: **LILYGO T-CAN485 / original ESP32**, not ESP32-C5 or ESP32-S3, **plus external MCP2518FD + ATA6560 SPI CAN FD module**. Verify the PCB variant and both schematics **before any wiring**.

References:
- https://lilygo.cc/products/t-can485
- https://github.com/Xinyuan-LILYGO/T-CAN485
- https://github.com/Xinyuan-LILYGO/T-CAN485/blob/arduino-esp32-libs_v3.0.1/lib/Mylibrary/pin_config.h

## Pins still to be assigned

| Signal | Current status | Acceptance test |
|---|---|---|
| Native TWAI CAN TX/RX | Onboard Classical CAN only; leave electrically separate from FD bus | Confirm pinout; never present CAN FD frames to TWAI |
| **MCP2518FD SCK / MOSI / MISO** | **Unassigned**; may share SPI signals with SD only after schematic review | Verify electrical levels, bus conflicts and sustained SD+CAN reads |
| **MCP2518FD CS** | **Unassigned**, must be separate from SD CS | Ensure chip selects are mutually exclusive |
| **MCP2518FD INT** | **Unassigned**, choose interrupt-capable free GPIO | Verify IRQ latency and no missed frames under load |
| **ATA6560 NSIL / STBY** | Unknown: must verify whether the purchased module exposes controls | Require hardware silent receiver if possible; prove transmit stage is disabled |
| **MCP2518FD module power** | **Unconfirmed 3,3-V logic / 5-V transceiver**; do not wire directly by label alone | Cross-check regulators, level translation, power rails and transceiver RXD -> controller compatibility |
| GNSS UART TX -> ESP32 RX | Not assigned | Read valid NMEA at expected voltage level |
| GNSS UART RX <- ESP32 TX | Optional; avoid until needed | GNSS configuration without boot-strap conflicts |
| IMU SDA/SCL | Not assigned | WHO_AM_I and I²C bus scan |
| IMU 3.3V / GND | Must verify breakout's regulator and pull-ups | Correct logic levels |
| microSD CLK/MISO/MOSI/CS | Reference manufacturer's pin config: SCK=14, MISO=2, MOSI=15, CS=13 **for one firmware/revision** | Verify exact board schematic; GPIO2/15 boot-strap conflicts and SD/CAN SPI sharing |
| USB UART | Board-defined | Heartbeat and flash/monitor |

## Rules

- Reserve all bootstrapping pins, flash pins and pins used by onboard RS485, CAN, SD and USB.
- MCP2518FD requires SPI + unique CS + at least one IRQ and correct oscillator configuration. Do not assign arbitrary GPIOs without physical revision and board-level signal mapping.
- ATA6560 uses a **5-V-compatible logic interface**, unlike the ATA6561 with a separate VIO supply. Confirm the whole purchased module is safe with a 3,3-V ESP32 and 3,3-V MCP2518FD, especially RXD voltage and Silent mode control; product descriptions alone are insufficient.
- Read the official schematic and example code for **the purchased revision**; do not trust generic ESP32DevKit wiring diagrams.
- Match the GNSS UART output voltage and IMU pull-up rail to the ESP32's **3.3-V GPIO** ratings.
- The current starter firmware does **not** configure any of these external pins.
- Record evidence (photos, schematic commit, continuity measurements) in a future pin-map revision before soldering.
