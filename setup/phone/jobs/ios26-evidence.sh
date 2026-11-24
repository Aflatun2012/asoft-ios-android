# K18: what launchd wrote on the disk of a DataMigration boot that stalled (PhoneSetup26.collectLaunchd), on a throwaway
# overlay of that boot's root.qcow2: in_root's fsck replays the HFS+ journal in the overlay, nothing is written to root.qcow2.
# launchd_evidence.py reads /private/var/log/com.apple.xpc.launchd/launchd.log (+ .1) and ReportCrash's folder, and writes
# the sections the record carries (LaunchdEvidence.java) to phone/logs/{EVIDENCE_FILE}
progress 10 "launchd's log of the stalled boot"
disk_tools
mkdir -p "$A/phone/logs"
in_root root-evidence.qcow2 <<'EVIDENCE'
python3 -I $A/phone/launchd_evidence.py $R --out $A/phone/logs/{EVIDENCE_FILE} --budget 200 --max-bytes 400000000
EVIDENCE
progress 95 "done"
ls -l "$A/phone/logs"
