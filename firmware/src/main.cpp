/**
 * M0 bench-only smoke test. Advertises Bluetooth Classic SPP and publishes heartbeat.
 * No CAN/GNSS/IMU/SD code, no car interface, no GPIO transceiver initialization.
 * Target: LILYGO T-CAN485 original ESP32 (NOT ESP32-C5/S3).
 */
#include <Arduino.h>
#include <BluetoothSerial.h>
#include <esp_timer.h>
#include <inttypes.h>

BluetoothSerial bt;
static uint32_t sequenceNo = 0;
static uint32_t lastHeartbeatMs = 0;
static bool btStarted = false;

void setup() {
  Serial.begin(115200);
  delay(200);
  btStarted = bt.begin("URN-VEHICLE-NODE");
  Serial.println("URN Vehicle Node M0 - USB-powered bench mode, CAN disabled");
  if (!btStarted) Serial.println("ERROR: Bluetooth Classic SPP initialization failed");
}

void loop() {
  const uint32_t nowMs = millis();
  if (static_cast<uint32_t>(nowMs - lastHeartbeatMs) >= 1000U) {
    lastHeartbeatMs = nowMs;
    const uint64_t deviceUs = static_cast<uint64_t>(esp_timer_get_time());
    char line[128];
    snprintf(line, sizeof(line), "URN1,H,%" PRIu32 ",%" PRIu64 ",can0|gnss0|imu0|sd0",
             sequenceNo++, deviceUs);
    Serial.println(line);
    if (btStarted && bt.hasClient()) bt.println(line);
  }
  delay(10);
}
