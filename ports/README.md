# Ports of the rooted mode

The rooted mode (iOS 27 on the phone's own kernel, Android stopped while it runs) is offered on the phones that have a port
here. A port is a data file: it says which phone it is for, what state it is in and what was tested. It holds no command and
no path to write to.

```
ports/
  schema/port-1.toml                   the format of a port file; the app and its tests read it
  device/<maker>/<device>/port.toml    one phone: samsung/pa3q (Galaxy S25 Ultra), samsung/e3q (Galaxy S24 Ultra)
```

What reads these files:

- The app. The build copies the folder into the app (`PortData`, made by `app/build.gradle`); `RootedDevice` takes a phone
  when a port's `[match]` agrees with it (model starts with a `model_prefix`, `device` and `soc` the same).
- The session script's phone list (`DEVICES-BEGIN` / `DEVICES-END` in `app/src/main/assets/rooted/asoft_session.sh`). It is
  a copy that must say the same; `RootedScriptTest` fails when it does not, and names the lines it should have.
- The Start question: the tier when it is not `works`, every `[status]` row that is not `ok`, an Android version outside
  `tested_sdk`, and a maintainer's `needs_update` (no Start until the port is updated).

To add a phone, run "Request a port for this phone" on it (the phone's own facts go into a GitHub issue after you have read
them), or copy a port file, change `[match]`, `[panel]`, `[status]` and `tested_sdk` to what you saw, and keep the folder's
name equal to `device`. `tools/port-request/decode.py` turns such an issue back into the facts and a draft `port.toml`.
Everything in `[status]` that nobody ran is `untested`.

A file with a mistake takes only its own phone away; the tests name the line.
