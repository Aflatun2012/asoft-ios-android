# Ports of the rooted mode

The rooted mode (iOS 27 on the phone's own kernel, Android stopped while it runs) is offered on the phones that have a port
here. A port is a data file: it says which phone it is for, what state it is in and what was tested. It holds no command and
no path to write to.

```
ports/
  schema/port-1.toml                   the format of a port file; the app and its tests read it
  device/<maker>/<device>/port.toml    one phone: samsung/pa3q (Galaxy S25 Ultra), samsung/e3q (Galaxy S24 Ultra),
                                       samsung/pa1q (Galaxy S25), samsung/m3q (Galaxy S26 Ultra)
  vendor/<name>/rom.toml               what the phones of one maker's ROM share (vendor/samsung-oneui)
  soc/<name>/_family.toml              what the phones of one SoC family share (soc/qcom)
  flags.json                           the maintainer's warnings and stops, read from GitHub at Start (below)
  requests/<maker>/<device>/*.md       port requests sent as pull requests, and the summary and draft made from each
                                       after its merge (requests/README.md); the app does not read them
```

What reads these files:

- The app. The build copies the folder into the app (`PortData`, made by `app/build.gradle`); `RootedDevice` takes a phone
  when a port's `[match]` agrees with it (model starts with a `model_prefix`, `device` and `soc` the same).
- The session script's phone list (`DEVICES-BEGIN` / `DEVICES-END` in `app/src/main/assets/rooted/asoft_session.sh`). It is
  a copy that must say the same; `RootedScriptTest` fails when it does not, and names the lines it should have.
- The rooted mode itself. The app resolves the phone's port (the phone's own file, then the vendor layer, the SoC layer, the
  format's default) into one flat file, `port.conf`, and puts it into the stage (`put port.conf`). The session script reads it
  with a strict reader (never sourced), the way back reads its copy, and the engine gets it as `ONEIOS_PORT`. Section "What a
  port says about the phone's nodes" below.
- The Start question: the tier when it is not `works`, every `[status]` row that is not `ok`, an Android version outside
  `tested_sdk`, and a maintainer's `needs_update` (no Start until the port is updated).

To add a phone, run "Request a port for this phone" on it: the phone's own facts go to GitHub after you have read them, as
a pull request that adds one small file under `requests/` (two steps in the app: your fork once, then the file), or as an
issue; the app offers both and sends nothing itself. A check on the pull request writes the request out readably, and
after the merge a summary and a draft `port.toml` appear next to it (requests/README.md).
`tools/port-request/decode.py` does the same by hand for a request's file or an issue's text. Or copy a port file, change
`[match]`, `[panel]`, `[status]` and `tested_sdk` to what you saw, change `uses` and the data tables to the names your
phone has (below), and keep the folder's name equal to `device`. Everything in `[status]` that nobody ran is `untested`.

A file with a mistake takes only its own phone away; the tests name the line. A mistake in a layer file takes away the phones
that use it, and only those.

## What a port says about the phone's nodes

Below `[port]`, `[match]`, `[panel]` and `[status]` a port file (or a layer file) may have the data tables `[thermal]`,
`[battery]`, `[brightness]`, `[sensors]`, `[touch]`, `[haptics]`, `[gpu]`, `[clocks]`, `[watchdog]`, `[back]`, `[bluetooth]`,
`[wifi]` and `[modem]`: the names and numbers the rooted mode used to carry in its engine and scripts (the thermal zones
and the case thermistors, the heat steps iOS is told about, the touch controller's wake node, the light sensor and the
vibrator, One UI's clock caps, the watchdog, the services the way back restarts, the KGSL nodes, the modem's bind ids, the
Bluetooth HAL, the Wi-Fi interface). Every key is in `schema/port-1.toml` with its role (what the value is for), its range and its
default; the file says only what differs from the default or from the layers it uses:

```toml
[port]
uses     = ["vendor/samsung-oneui/rom", "soc/qcom/_family"]   # files of ports/ without .toml, one of each kind at most
reviewed = ["thermal"]                                        # see below

[back]
launcher = "com.sec.android.app.launcher"
```

- A key's value is the phone's own, else the vendor layer's, then the SoC layer's, then the schema's default. The defaults of
  the keys that name a node or a service of one maker are empty: a phone that does not say it has such a node does not get one.
- The roles tell what a value may be: a name that is only looked for, a node that is only read, or a node that root writes to
  (`write-limit`, `write-switch`, `write-restore`, `write-feed`). A write role has a pattern that fixes where (under
  `/sys/class/<n>`, `/dev/<n>`, ...); `..` and `//` are refused everywhere, and so is a number outside its range.
- A temperature step that is looser than the default (`thermal.skin`, `skin_on_power`, `soc`, `battery`) needs `reviewed =
  ["thermal"]` in `[port]`: a maintainer reads those in the pull request.
- Nothing here is a command. A name that is not in the format needs a new format number and a change of the engine.

`PortConf` (app) writes the resolved file, one `table.key=value` line per key in the schema's order, and the scripts and the engine
read exactly that; a copy of the S25's is the test resource `app/src/test/resources/com/asoft/ios/s25-port.conf`.

## flags.json: warn or stop a port without a new app

When a port breaks with a new Android or a new app, a new APK is slow. `flags.json` on the `main` branch is read by the app
when a rooted Start is asked for (one plain GET of this file, a few seconds at most, no data about the phone or the person):

```json
{ "format": 1, "ports": { "samsung/pa3q": { "block": "the return fails after the June update", "warn": "sound may stop" } } }
```

- The key is the port's folder under `device/`. `block` stops the rooted mode on that phone: the person sees the reason and
  "Request a port update". `warn` shows a warning with "Try anyway".
- It can only restrict. It cannot start a phone that has no port, cannot clear a `needs_update` that the port file has, and
  every other key is ignored. A text is one short line (300 characters).
- When it cannot be read (no network, a file that is not format 1) the flags of the port files in the app are what counts, and
  an earlier answer is not kept.
- Once the cause is fixed, take the entry out; when the fix is in a port file, put `needs_update` away in the same change.
