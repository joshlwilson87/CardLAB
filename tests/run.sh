#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
classes="$(mktemp -d)"
trap 'rm -rf "$classes"' EXIT
src=app/src/main/java
javac -d "$classes" "$src"/com/cardlab/android/VersionOrder.java \
    "$src"/com/cardlab/android/nfc/{CardHardware,DestinationPolicy,GenericCardProvenance,CardMaintenance,CardWrite,MemoryPolicy,Payload,UltralightProbe,YotoLink}.java \
    "$src"/dev/dovie/yotocopy/TagMemory.java tests/*.java
for test in MemoryPolicyTest PayloadTest VersionOrderTest \
    dev.dovie.yotocopy.TagMemoryTest com.cardlab.android.nfc.CardMaintenanceTest com.cardlab.android.nfc.CardWriteTest \
    com.cardlab.android.nfc.NfcCompatibilityTest com.cardlab.android.nfc.DestinationPolicyTest; do
    java -cp "$classes" "$test"
done
