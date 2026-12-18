# Safety policy: Vehicle Node

**Bench prototype, not an automotive-certified device.**

## Non-negotiable boundaries

1. M0/M1 operate on a bench from a safe, regulated USB power source. **Do not connect unfinished electronics to any vehicle's OBD port**.
2. The T-CAN485 board's specified input range must not be interpreted as tolerance for automotive load dumps or unsuppressed 12-V electrical transients. Before in-car use, select and bench-test a protected automotive DC/DC stage with fuse, reverse-polarity and transient protections.
3. For CAN FD, enforce **MCP2518FD Listen Only** (no transmissions, no ACK), verify its operation mode through SPI and additionally assert **ATA6560 hardware Silent mode (NSIL)** if the purchased board exposes the line. Disable all transmit APIs; prove both properties with a separate laboratory CAN FD bus.
   **The onboard ESP32 TWAI is Classical CAN-only and must not be connected to the CAN FD bus**: it may interpret FD frames as protocol errors. An ESP32 sketch that merely does not call transmit is not enough.
4. Verify CAN transceiver behavior, bus topology, termination and electrical isolation. Check whether the MCP2518FD module has an **onboard 120-ohm resistor or jumper** and remove/disable it when attaching a listener to an already terminated bus.
5. The OBD pinout must be checked against service documentation and verified at the physical connector. NEVER guess automotive pin assignments from an online snippet.
6. Never perform active UDS commands, security access, adaptations, coding or ECU writes during vehicle-node experiments. Passive capture only for MVP.
7. Do not probe or splice into brake/ESC/FlexRay or other safety-critical wiring without a vehicle-specific wiring diagram and qualified installation review.
8. No unsecured cables near pedals/steering/airbags; fix the device and GNSS antenna firmly. Logging configuration must not distract the driver.
9. Handle recorded tracks, coordinates and chassis-specific data as potentially sensitive: no automatic public uploads and no committing real driving logs to Git.
10. Implement visible error/drop counters, startup self-checks, watchdog, safe shutdown and SD write failure reporting.
11. Confirm **5-V ATA6560 and 3,3-V MCP2518FD/ESP32** interoperability with the actual board schematic: never connect a 5-V digital output directly to an ESP32 GPIO. Confirm regulator polarity and separate supply rails; do not assume SPI CAN FD modules are all wired alike.
12. Test bus rates against the **transceiver's 5-Mbit/s CAN FD rating**, not merely the MCP2518FD controller's 8-Mbit/s maximum. Do not use unidentified CAN wiring or guess the vehicle's internal bus rates.

## Release gate before vehicle connection

- [ ] Physical board variant identified; wiring reviewed against its schematic.
- [ ] Supply, ground, fusing, transient protection and enclosure verified on a bench.
- [ ] Firmware transmit functions not compiled into read-only profile; MCP2518FD Listen Only and, if available, ATA6560 NSIL hardware Silent behavior experimentally proven.
- [ ] Original ESP32 TWAI isolated from CAN FD bus; no CAN FD frames delivered to Classic-only interface.
- [ ] Exact FD module wiring and 3,3-V/5-V logic compatibility validated.
- [ ] Isolated laboratory bus tests show no induced message errors or unwanted ACKs.
- [ ] Reader operation without a card is verified. If an SD backup is fitted, logging survives power interruptions without silent corruption.
- [ ] Device disconnect/low-voltage behavior checked.
- [ ] Actual vehicle network information and Gateway limitations documented.
- [ ] Separate authorization for stationary vehicle experiment recorded.

**No driving test until a physically safe, mechanically secured system has passed these gates.**
