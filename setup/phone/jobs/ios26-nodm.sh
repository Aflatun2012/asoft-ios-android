# The seed of a setup without DataMigration for a disk whose apps step did not write it: a setup begun on a build
# without the switch (0.1.7 and earlier) or with the box off, and the box on now (PhoneSetup26.lateSeed, NoDataMigration).
# root26-nodm.py on the second boot's own new layer (root.qcow2), before that boot: the same script and the same files as
# apply-staged.sh's run of it in the apps job (LastSystemVersion; the MCMeta files only where profiled made them)
progress 2 "what DataMigration would leave"
disk_tools
in_root root.qcow2 <<'SEED'
python3 -I $S/root26-nodm.py $R
ls -l $R/private/var/mobile/Library/Preferences/com.apple.migration.plist
SEED
progress 4 "done"
