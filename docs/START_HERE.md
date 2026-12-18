# Start with the phone recorder

Follow the [mobile quick start](../mobile/README.md) to record a session without external equipment. The [three configurations](decisions/0003-phone-recorder.md) share one phone-owned archive. The commands below are for optional reader development.

Repository: https://github.com/falcon-ts50/race-logger-urn-vehicle-node

This repository already exists. Do **not** execute `gh repo create` again. The initial prototype is proposed through a feature branch and pull request. Preserve the existing repository `LICENSE` (Apache-2.0), code-of-conduct, and GitHub templates.

## 1. Host-only tests

```bash
python tools/check_stream.py samples/demo.urnlog
python -m unittest discover -s tests -v
```

## 2. Firmware M0

The ESP32 starter only emits USB/Bluetooth heartbeat; the current platformio configuration does not activate CAN, GNSS, IMU or SD.

```bash
cd firmware
pio run
pio run -t upload
pio device monitor -b 115200
```

The firmware has **not** been compiled or run on physical hardware yet. The initial board ID is a candidate for the original ESP32 variant, not a confirmed hardware mapping.

## 3. First hardware purchase gate

Read [BOM.md](BOM.md), [PINOUT.md](PINOUT.md) and [SAFETY.md](SAFETY.md). Do not connect this bench prototype to a vehicle or feed unprotected vehicle supply into it.

## 4. Relationship to main project

See [PROJECT_CONTEXT.md](PROJECT_CONTEXT.md) for a context handoff to a separate ChatGPT Project. Implementation and issues for the hardware belong here; the separate Java application lives at https://github.com/falcon-ts50/race-logger-urn.

For local development:

```bash
git clone https://github.com/falcon-ts50/race-logger-urn-vehicle-node.git
cd race-logger-urn-vehicle-node
git switch -c feature/first-bench-test
```
