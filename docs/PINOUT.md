# Pinout status — candidate hardware only

Target: **LILYGO T-CAN485 / original ESP32**, not ESP32-C5 or ESP32-S3. Verify PCB marking and manufacturer's schematic **before connecting external modules**.

References:
- https://lilygo.cc/products/t-can485
- https://github.com/Xinyuan-LILYGO/T-CAN485
- https://github.com/Xinyuan-LILYGO/T-CAN485/blob/arduino-esp32-libs_v3.0.1/lib/Mylibrary/pin_config.h

## Pins still to be assigned

| Signal | Current status | Acceptance test |
|---|---|---|
| CAN TX/RX | Board transceiver connections depend on exact revision | Confirm schematic; test listen-only with lab traffic |
| GNSS UART TX -> ESP32 RX | Not assigned | Read valid NMEA at expected voltage level |
| GNSS UART RX <- ESP32 TX | Optional; avoid until needed | GNSS configuration without boot-strap conflicts |
| IMU SDA/SCL | Not assigned | WHO_AM_I and I²C bus scan |
| IMU 3.3V / GND | Must verify breakout's regulator and pull-ups | Correct logic levels |
| microSD CLK/MISO/MOSI/CS | Board-defined; exact revision unconfirmed | Read/write stress tests |
| USB UART | Board-defined | Heartbeat and flash/monitor |

## Rules

- Reserve all bootstrapping pins, flash pins and pins used by onboard RS485, CAN, SD and USB.
- Read the official schematic and example code for **the purchased revision**; do not trust generic ESP32DevKit wiring diagrams.
- Match the GNSS UART output voltage and IMU pull-up rail to the ESP32's **3.3-V GPIO** ratings.
- The current starter firmware does **not** configure any of these external pins.
- Record evidence (photos, schematic commit, continuity measurements) in a future pin-map revision before soldering.
