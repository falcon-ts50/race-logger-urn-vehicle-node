# Safety policy: Vehicle Node

**Bench prototype, not an automotive-certified device.**

## Non-negotiable boundaries

1. M0/M1 operate on a bench from a safe, regulated USB power source. **Do not connect unfinished electronics to the Audi OBD port**.
2. The T-CAN485 board's specified input range must not be interpreted as tolerance for automotive load dumps or unsuppressed 12-V electrical transients. Before in-car use, select and bench-test a protected automotive DC/DC stage with fuse, reverse-polarity and transient protections.
3. For any future CAN work, enforce **controller listen-only/bus-monitor mode** (no transmissions, no ACK), disable all transmit APIs and confirm the behavior on a **separate laboratory CAN bus** first. An ESP32 sketch that merely does not call transmit is not enough.
4. Verify CAN transceiver behavior, bus topology, termination and electrical isolation. Do not add a 120-ohm termination to a correctly terminated vehicle network.
5. The OBD pinout must be checked against service documentation and verified at the physical connector. NEVER guess automotive pin assignments from an online snippet.
6. Never perform active UDS commands, security access, adaptations, coding or ECU writes during vehicle-node experiments. Passive capture only for MVP.
7. Do not probe or splice into brake/ESC/FlexRay or other safety-critical wiring without a vehicle-specific wiring diagram and qualified installation review.
8. No unsecured cables near pedals/steering/airbags; fix the device and GNSS antenna firmly. Logging configuration must not distract the driver.
9. Handle recorded tracks, coordinates and chassis-specific data as potentially sensitive: no automatic public uploads and no committing real driving logs to Git.
10. Implement visible error/drop counters, startup self-checks, watchdog, safe shutdown and SD write failure reporting.

## Release gate before vehicle connection

- [ ] Physical board variant identified; wiring reviewed against its schematic.
- [ ] Supply, ground, fusing, transient protection and enclosure verified on a bench.
- [ ] Firmware transmit functions not compiled into read-only profile; bus-monitor behavior experimentally proven.
- [ ] Isolated laboratory bus tests show no induced message errors or unwanted ACKs.
- [ ] Local SD logging survives power interruptions without silent corruption.
- [ ] Device disconnect/low-voltage behavior checked.
- [ ] Actual vehicle network information and Gateway limitations documented.
- [ ] Separate authorization for stationary vehicle experiment recorded.

**No driving test until a physically safe, mechanically secured system has passed these gates.**
