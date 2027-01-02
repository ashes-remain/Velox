# Velox wire protocol, version 1

Both apps (Android, Windows) implement exactly this. All integers are **big-endian**. Text is **UTF-8**. JSON keys are short on purpose.

## Ports

| Port | Use |
|---|---|
| UDP 47700 | Discovery broadcasts |
| TCP 47701 | Everything else (control, data, speed test) |

## 1. Discovery (UDP 47700)

Every 2 s each device broadcasts to `255.255.255.255` and to each interface's directed broadcast address:

```json
{"app":"velox","v":1,"id":"<uuid>","name":"Redmagic 11 Pro","plat":"android","port":47701,"paths":["router"]}
```

- `id` is a random UUID created on first launch and kept forever.
- The peer's address is the packet's source IP.
- Ignore packets with our own `id`. A peer is offline after 8 s without a packet and without a live control connection.
- `paths` lists what the device currently offers: `router`, `direct`, `hotspot`.

## 2. TCP preface

Every TCP connection to 47701 starts with 5 bytes from the client:

```
"VLX1" (4 ASCII bytes) + kind (1 byte)
```

| kind | Meaning |
|---|---|
| 1 | Control |
| 2 | Transfer data |
| 3 | Speed test sink (client uploads) |
| 4 | Speed test source (client downloads) |

For kinds 2–4 the client then sends one **JSON frame** with parameters.

**JSON frame** = `u32 length` + `length` bytes of UTF-8 JSON. Max 16 MiB.

## 3. Control (kind 1)

Both sides exchange JSON frames. The first frame from **each** side is:

```json
{"t":"hello","id":"<uuid>","name":"...","plat":"android|windows","ver":"0.1.0"}
```

Connection rule: when a device sees a discovered peer with no live control connection, the device whose `id` sorts **lower** dials. A control connection may also be opened briefly to deliver one message (a "one-shot"): `hello`, the message, close.

### Messages

| `t` | Direction | Fields | Notes |
|---|---|---|---|
| `ping` / `pong` | any | `n`, `ts` | Latency. `pong` echoes `n`, `ts`. |
| `msg` | any | `id`, `text` | Chat text. Express lane: never queued. |
| `offer` | sender → receiver | `xfer`, `files[]`, `streams`, `chunk` | See §4. |
| `accept` | receiver → sender | `xfer`, `skip[]` | `skip` = file indexes already present (same size + date). |
| `wait` | receiver → sender | `xfer` | Link busy; sender retries in 2 s. |
| `reject` | receiver → sender | `xfer`, `reason` | e.g. not enough space. |
| `progress` | receiver → sender | `xfer`, `done` | Every ~400 ms while receiving. Both devices display the receiver's confirmed byte count. |
| `done` | receiver → sender | `xfer`, `ok`, `files`, `bytes`, `ms`, `datesOk`, `datesFailed`, `renamed`, `error?` | Final report. |
| `cancel` | any | `xfer` | Abort the transfer (either side, queued or running). The receiver deletes its `.velox-part` files. |
| `already` | receiver → sender | `xfer` | Every file is already there (same size and date): nothing to send. |
| `ka` | any | | Keep-alive, sent after 4 s of silence. A link with nothing received for 15 s is closed and redialed. |
| `pause` | any | `xfer`, `on` | Pause (`on: true`) or resume. The sender stops handing out chunks; paused time is left out of the speed. |
| `linkinfo_req` / `linkinfo` | any | `wifi{}` | Radio details for the speed test. |
| `race_start` | any → Windows | `routes[]?`, `deep?` | Ask the Windows side to test. No `routes` = all. `deep` = one route, 1/2/4/8 streams × 3 s. |
| `race_progress` | Windows → phone | `text` | Status line. |
| `p2p_create` | Windows → phone | | Phone creates a Wi-Fi Direct group (5 GHz when possible). |
| `p2p_ready` | phone → Windows | `ssid`, `pass`, `ip`, `freq` | `ip` is the group owner address (normally `192.168.49.1`). |
| `p2p_failed` | phone → Windows | `reason` | |
| `p2p_end` | Windows → phone | | Remove the group. May arrive over any path. |
| `hotspot_join` | Windows → phone | `ssid`, `pass`, `ip` | Phone joins the PC hotspot and runs the test itself. |
| `hotspot_result` | phone → Windows | `ok`, `up`, `down`, `rtt`, `streams`, `reason?` | Sent as a one-shot over whichever path works. |
| `race_result` | Windows → phone | `routes[]`, `winner`, `streams{}` | `routes[]`: `{route, ok, up, down, rtt, note, streams}`; speeds in Mbit/s. `streams{}` = best stream count per route. |
| `route_want` | phone → Windows | `bytes` | Phone is about to send a big job (500 MB+). Windows answers `route_active` or `route_none`. |
| `route_join` | Windows → phone | `route`, `ssid?`, `pass?`, `ip?` | Join the route Windows set up. `hotspot`: phone joins, then opens a new control connection to `ip`. `direct`: the group from `p2p_create` is already up; Windows dials `192.168.49.1`. |
| `route_failed` | phone → Windows | `reason` | Could not join; stay on the router. |
| `route_active` | Windows → phone | `route` | The switched route is live (sent on the new control connection). |
| `route_none` | Windows → phone | | No switch; send over the current route. |
| `route_down` | Windows → phone | | Idle for ~15 s: leave the switched route, go back to the router. |

## 4. Transfers

### Offer

```json
{"t":"offer","xfer":"<uuid>","streams":4,"chunk":8388608,
 "files":[{"i":0,"path":"Trip/IMG_0001.jpg","size":4194304,"mtime":1734300000123,"ctime":1734300000000},
          {"i":1,"path":"Trip/Empty","dir":true,"mtime":1734300000000}]}
```

- `path` uses `/` separators and is relative to the batch root. Folder structure is recreated under the receiver's Velox folder.
- `mtime` / `ctime` are milliseconds since the Unix epoch (UTC). `ctime` is optional.
- Directory entries (`dir: true`) carry empty folders and folder dates.

### Data connections (kind 2)

The sender opens `streams` connections. Preface JSON: `{"xfer":"<uuid>","from":"<sender id>"}`. Then repeated **chunk frames**:

```
u32 fileIndex | u64 offset | u32 length | u32 crc32 | length bytes
```

- `crc32` is standard CRC-32 (zlib / IEEE 802.3) of the payload.
- An **end frame** has `fileIndex = 0xFFFFFFFF` and zeros for the rest. The sender then closes the connection.
- Chunks are taken from one shared queue in natural file order, so small files flow back-to-back with no per-file round trip, and big files spread across all streams.

### Receiver rules

1. On `offer`: check free space (minus skipped files). Not enough → `reject`.
2. Files already present with the same size and a modified date within 2 s → listed in `skip`.
3. A different file with the same name → keep both: `name (2).ext`.
4. Write each file to `<final>.velox-part`, preallocated to its full size, using positional writes.
5. When a file's last byte arrives: close → rename to final name → **set modified date** (and created date on Windows) → verify → (Android) media scan.
6. After all data connections end: create empty folders, then set folder dates deepest-first (best effort), then send `done`.
7. A CRC mismatch fails the transfer (`done` with `ok:false`). Per-chunk resend comes with resume in v0.2.

Windows-illegal characters `: * ? " < > |` are replaced with look-alikes (`꞉ ∗ ？ ″ ‹ › ∣`) and counted in `renamed`.

### Link sharing (queue)

Only one bulk job uses the link at a time, whichever direction:

- A device that is sending or receiving data answers a new `offer` with `wait`.
- If both devices have an outstanding offer, the device with the **lower** `id` answers `wait`, the higher one accepts.
- Chat messages (`msg`) are never queued.

## 5. Speed test

### Sink (kind 3): measures client → server
Preface JSON `{"secs":3}`. The client streams bytes until done, then half-closes (shutdown output). The server replies `u64 bytesReceived` + `u64 elapsedMicros` and closes.

### Source (kind 4): measures server → client
Preface JSON `{"secs":3}`. The server streams bytes for `secs` seconds and closes. The client counts.

A full test runs latency (10 pings), then upload and download with 1, 2, 4 and 8 parallel connections, plus a local disk write/read test, and exchanges `linkinfo`.

## 6. Route race

Run by the Windows app (either side can request it with `race_start`). Each route is tested with 2, 4 and 8 streams, upload and download, 2 s each; the best stream count is kept per route and used by automatic tuning for files of 64 MB+.

1. **Router:** test over the current shared network.
2. **Hotspot (PC hosts):** Windows starts its Mobile Hotspot with a temporary name and password (or reuses one that is already on) → `hotspot_join` → phone joins, tests against `ip`, sends `hotspot_result` → Windows stops the hotspot (only if it started it) and restores its previous settings. Windows waits up to ~25 s for its internet profile before starting.
3. **Wi-Fi Direct (phone hosts):** `p2p_create` → phone replies `p2p_ready` → Windows joins the group as a normal Wi-Fi client, tests against `ip`, sends `p2p_end`, then reconnects to its previous Wi-Fi network. Last, because the PC leaves its Wi-Fi for it.

The fastest working route (by the lower of up/down) is the `winner`. Windows stores the result per phone.

## 7. Automatic route switch

For jobs of 500 MB+ between a PC and a phone, using the last race with that phone. Policy (Windows setting):

- **Keep the PC's internet** (default): if the best route that keeps the PC online (router or hotspot) scores within 15% of the fastest, use it; otherwise the fastest.
- **Always fastest.**

If the pick is the router, nothing changes. Otherwise Windows sets the route up (`route_join`), both sides move the control connection to it, and data streams follow the control connection's address. After ~15 s with nothing to send, Windows sends `route_down` and both return to the router.

Routes are recognised by subnet: `192.168.137.x` = PC hotspot, `192.168.49.x` = Wi-Fi Direct, anything else = router. Discovery `paths` lists the routes the sender has addresses on.


## 8. Reconnecting

Normally the device with the lower id dials the control connection. If a device has had no control connection for 5 s, it dials too, whatever its id. When both links arrive, each side keeps the one dialed by the lower id (a switched-route link always wins), so both end up on the same one.

## 9. Bluetooth beacon (BLE)

Every device advertises manufacturer data, company `0xFFFF`: `'V' 'X' ver plat routes id[4] name`. `plat`: 1 Android, 2 Windows. `id[4]` = first 8 hex digits of the device id. `name` = up to 14 bytes UTF-8. Phones add a scan response, company `0xFFFE`: `'V' 'W' ssid`. `routes` bits: 1 on a router network · 2 can host Wi-Fi Direct · 4 can host a hotspot · 8 hotspot on.

GATT service `7e1a0001-5643-4f58-9a1e-56454c4f5801`, characteristic `7e1a0002-…` (read/write). Write one byte: `1` = "PC, start your hotspot", `2` = "phone, create a Wi-Fi Direct group". `3` + PC id[4] (PC → phone) = "join my hotspot": the phone then does `1`. `4` + PC id[4] + ssid `\0` password (PC → phone) = "join my hotspot" (the PC sends the details; the phone doesn't connect back). `5` + phone id[4] + pref (phone → PC; pref 0 = PC picks, 1 = hotspot, 2 = Wi-Fi Direct) = "connect us": the PC answers with hotspot details, or `{"do":"direct"}` and sets up Wi-Fi Direct itself. `7` = "close the Wi-Fi Direct group you made for me". Long writes (prepared writes) are accepted. The PC's connectable advert carries service data `'V' 'X' id[4]` so a phone can tell it apart. The choice follows the saved test results (hotspot if within 15%).

With no shared router, the speed test is coordinated over Bluetooth: the PC links the hotspot (`3`), measures, closes it; links Wi-Fi Direct (`2`), measures, closes it; then reconnects on the best and reports. Then read (repeat while it returns `{"wait":true}`): `{ssid, pass, ip, id, name}` or `{error}` / `p2p_failed`. The asking side joins that network and opens a normal control connection to `ip`. The link is held until idle for 5 minutes. The beacon does not encrypt anything yet (encryption is planned).


## 10. Route picked by hand

`route_set` {`route`: auto | router | hotspot | direct} (phone → PC): the PC sets that route up and keeps it until changed (`auto` clears it). Not saved: every start is Auto.

## 11. Phone ↔ phone Wi-Fi Direct

One phone hosts (`p2p_create` → `p2p_ready` over the router link, or GATT `2` over Bluetooth); the other joins as a Wi-Fi Direct client (Android 10+, no prompt) and both keep their normal Wi-Fi. Data connections go to the group owner's address (`192.168.49.1`); the control connection stays on the router when there is one. `p2p_end` (or GATT `7`) closes the group.

## 12. QR pairing

`velox://pair?v=1&id=…&n=…&pl=windows|android&ips=<router addresses>` plus, for a PC, `s`/`p`/`gw` (its hotspot), or for a phone, `ds`/`dp`/`gw` (its Wi-Fi Direct group). The scanner tries the router addresses first, then the hotspot or group.

## 13. Resume (v0.1.7)
- The receiver keeps `.velox-part` files and a record (`in_<xfer>`: files, pieces received, chunk size), saved every 2 s. The sender keeps `out_<xfer>` (file list, chunk size). Records expire after 3 days. Cancelling deletes both; finishing deletes both.
- On connect, the side holding `out_` sends `resume_offer {xfer, title, total}`; the receiver answers `resume_info {xfer, have, total}`. Both show "Continue?". The first `resume_answer {xfer, ok}` wins.
- On ok the sender re-offers with the same `xfer`, same `chunk` and `"resume": true`. The receiver reuses its half-files and replies `accept {skip, have: {"<file index>": [chunk numbers]}}`; only missing chunks are sent. If everything is there it replies `already`.

## 14. Waiting sends and messages (v0.1.7)
- A send to a device that isn't connected waits until it is (or until cancelled). If the device is seen over Bluetooth, the sender connects by itself once; Retry tries again.
- Messages typed while disconnected are kept (marked waiting) and sent on the next `hello`.

## 15. Wi-Fi Direct between phones, both ways (v0.1.7)
- `p2p_join {ssid, pass}` asks the other phone to join our group (or to swap roles when it already hosts). The joiner sends `p2p_joined {ip}` to the group owner so both sides send over the direct link. One group per pair is reused; `p2p_end` closes it.
- A route is checked (2 s TCP) before a send. A send that fails on a switched route is retried once over the router.
- If Android's "device to use" join screen fails, the phone shows a manual join banner (Wi-Fi settings + copy password) and remembers that for next time.

## 16. Pause (v0.1.8)
- Pausing stops the data streams cleanly: each sender stream writes a chunk header with index `0xFFFFFFFE` (pause) instead of the next chunk and ends. Nothing sits idle, so nothing can time out.
- Both sides keep their resume records; the receiver keeps its half-files and the same card. The sender parks the job.
- Resume (`pause {on:false}`, from either device, any time) re-offers with `resume: true`; only missing chunks are sent. A device that restarted meanwhile continues from its record. An interrupted card with a record shows Resume too.

## 17. Wi-Fi Direct addresses (v0.1.8)
- Newer Android may give a group any 192.168.x.x network, not 192.168.49.x. Addresses come from the group info and the Wi-Fi Direct adapter; `p2p_ready.ip` is the owner's real address. Each side registers the networks of groups it makes or joins, and labels routes from that.

## 18. Phone hotspot between phones (v0.1.8)
- `lohs_create` → the other phone opens Android's local-only hotspot and replies `lohs_ready {ssid, pass, ip}` or `lohs_failed {reason}`. This phone joins and sends `lohs_joined {ip}` (its address there).
- If that fails, roles swap: `lohs_join {ssid, pass, ip}` asks the other phone to join ours; it replies `lohs_joined {ip}` (empty ip + reason on failure).
- `lohs_end` closes it. An unused hotspot closes itself after 150 s.

## 19. Time budget, Stop, ways and shared results (v0.1.9)
- Tests run within 90 s (router 10 s, Wi-Fi Direct 35 s, hotspot 35 s). Requests that ask the other side to join carry `ms`, the time it may take. `race_stop` (phone → PC) stops the PC's race.
- `lohs_create {kind: "group"|"lohs"}`: the other phone hosts a Wi-Fi Direct group used as a hotspot, or Android's local-only hotspot. `lohs_join {ssid, pass, ip, kind, manual, ms}` asks it to join ours. The joiner finds the host from its network's gateway (DHCP server or default route), never from the announced address.
- `p2p_failed` / `lohs_failed` / `p2p_joined` with reason "busy…": the other side is testing or setting something up.
- `race_share {routes, streams, ways}`: after a phone-to-phone test the tester sends its results; the other phone saves them as its own ("them"/"us" swapped in `ways`).
- Stream counts are saved per device and route: `bs_<device id>_<route>`.

## 20. One pair, one picture (v0.1.10)
- `route_state {route, manual, mset, how, freq}`: sent whenever a device's route for the pair changes. Both devices show the other's route (`route`), and a pick by hand made on one device (`mset: true`) becomes the pick on the other. Values sent for other reasons (`mset: false`) never override a pick.
- `note {text, late?}`: every note shown in a chat is mirrored to the other device ("<name>: …"), never forwarded again. Notes made while the other device is away are sent when it's back (`late: true`).
- `test_line {text}`: a phone running a test streams its log to the other device line by line (the PC already sends `race_progress`).
- `xfer_streams {xfer, n}`: the sender switched route after the offer and uses `n` streams; the receiver expects that many.
- Routes are labelled from how the link was made (learned networks win over the usual 192.168.49.x / 137.x addresses).
- Closing messages (`p2p_end`, `lohs_end`, `route_down`) go over the connection, else straight to the other device's other addresses. A Wi-Fi Direct group or phone hotspot nobody uses closes itself after a minute.
- A Wi-Fi Direct link that's already open (made in Android's settings) is used as it is and never closed by Velox.
- Time budgets belong to the run that started them (a test, a route switch) and what it starts, so a transfer beside a test is never cut short.

## 21. Channels (v0.1.10)
- A device on the router and a hotspot/group at once has one radio: on different channels it hops between them (up to 10× slower). Radar (DFS) channels 52–144 can't host a hotspot or group.
- Phones create Wi-Fi Direct groups on the router's channel when it's a normal 5 GHz channel (Android 10+), then any 5 GHz, then Android's default.
- Tests show each device's band and channel, flag a radar router channel, and note "hops" when a link isn't on the router's channel. The PC prefers Wi-Fi Direct over a hopping hotspot even within the 15% rule.
- Big transfers use 8 streams on 5/6 GHz and switched routes (4 on 2.4 GHz) unless a test found a better number for that device.
- "Current link" test: measures whatever connects the pair now, ~10 s, sets nothing up (also while a route is set by hand).

## 22. Addresses after a switch, and the faster wire (v0.1.11)
- `route_active {route: "direct", ip}`: the PC tells the phone its own address on the Wi-Fi Direct group; the phone sends there (never to the PC's router address, which a PC on a cable keeps). Route names come from the address actually used.
- Discovery from a PC carries `addrs: [{ip, mbps, wired}]`. A PC on one network by cable and Wi-Fi sends through the faster adapter, and the test log says which (and flags a 100 Mbps cable).

## 23. Alerts (v0.1.11)
- Nothing new on the wire: each device notices messages and transfers arriving and shows unseen counts per device. A batch counts once. A stopped transfer shows red. Opening the chat clears it.

## 24. One leader per switch (v0.1.12)
- Whoever starts a switch (a pick by hand, a transfer, a test) leads it, retries included; the other device only follows.
- `route_join {…, sid}` carries a switch id. `route_cancel {sid}`: the leader gave up; the follower stops, and leaves the network if it joined late (never adopts a cancelled switch). The leader waits for the follower's last word before trying anything else, and tries again only with ≥15 s left.
- `route_failed {reason, sid, notseen}` / `hotspot_result {…, notseen}`: `notseen` means the phone scanned and couldn't see the hotspot; the PC restarts it once.
- Phones join a hotspot only after seeing it in a scan, asking Android for that exact network (radio address and security type). Once you've tapped Connect on Android's prompt (route menu → Approve hotspot), Android joins it by itself.

## 25. Tests (v0.1.12)
- Order: Router → Wi-Fi Direct → Hotspot (the hotspot may use what's left).
- Each route is measured with 8 streams (more if a test proved more), 3–4 s each way; deep tests also try 4, 2 and 16.
- Test log lines go to the other device live (`race_progress` from the PC, `test_line` from phones); lines that can't be delivered are kept and sent in order on reconnect. `test_stop` stops a phone's test from the other phone.
- Big transfers use 8 streams (4 on 2.4 GHz), more only if a test proved more is faster.

## 26. Clean tests, open links, shared results (v0.1.13)
- `clean_slate` → `clean_done {closed: [...]}`: before a test, the other device drops its leftovers (side connections, links with other devices, unused hotspots and groups). The tester does the same, then waits up to 10 s for the router connection before deciding anything.
- A setup request from the device a test runs with is always followed (it leads the test); requests from other devices are turned down while a test runs. Route changes wait until the test ends.
- Open fast links stay open while Velox runs; `route_close` (phone → PC) is "Back to router". Closing Velox closes its links.
- `results_table {routes: [{route, mbps, ok, at}]}`: the PC's latest result per route, sent after each test and on reconnect, so both devices show the same table and the same "best" (results older than 24 h don't count).
- `log_req` → `log_resp {text}`: "Collect both logs".
- `hello.ver`: a different version on the other device shows a banner.
- Measuring: a warm-up second before counting, several knocks before calling a link dead (the reason is logged), and 8 streams measured again at the end of deep tests.
- Hotspot joins never block on an empty scan; the scan's details are logged; if a side connection carries nothing, the whole app is sent through it for the test (second way); joining by hand opens Android's Wi-Fi panel.

## 27. Choosing routes, link health (v0.1.14)
- The fastest measured route wins; close results (within 10%) go to Wi-Fi Direct. The old "prefer the hotspot by 15%" rule is gone.
- The hotspot has to earn its place per pair: Auto uses it only if its last attempt with that device (test or switch) worked. A failed switch benches it until a test succeeds.
- `route_join.manual`: only a route picked by hand may open Android's Wi-Fi panel (when the phone can't see the hotspot); Auto never interrupts.
- Before sending on a switched route, the sender knocks for up to 10 s; if the link really doesn't answer, both devices go back to the router together (`route_close`).
- Open links are checked every 10 s; two misses in a row end them on both devices. A Wi-Fi Direct group counts as in use when any device reaches us through it (PCs join as ordinary Wi-Fi and aren't listed as group members).
- Streams: quick tests always measure 8 and never change the learned count; deep tests alternate 8 and 16 (8 → 16 → 8 → 16) and keep 16 only if it wins on average by more than 10%. Learned counts restart (`bs2_` keys).

## 28. Clear chat, switching mid-transfer, PC cleanup (v0.1.15)
- `clear_chat {speeds}`: clears the chat on the other device too (received files stay). `speeds: true` also forgets the speed results and learned settings with that device. If the other device is away, the request waits and is sent on its next hello.
- `route_want {bytes, force}`: `force` names a route the user agreed to move a running transfer to; the PC switches to it right away (no "is it worth it" check) and answers `route_active` or `route_none`.
- Moving a running transfer: only on the router, only when it's slower than 40 MB/s, only if another route measured at least 25% faster in the last 7 days, and only with more than 30 s left. The device that started the transfer asks once (Switch / Keep). Switch = pause, set up the route, continue (the usual pause/resume path).
- Results tables carry `hist`: up to 2 earlier results per route (Mbit/s, within 30 days), shown as "before: …".
- PC Wi-Fi profiles: named `Velox · <group name>`; recorded in `wlan-owned.json` before they're created. At startup a profile is deleted only if it's in the record, has the mark and holds the recorded network; a missing one just leaves the record. Join uses the Wi-Fi API with the profile in memory; netsh with a short-lived file (in the user's own app data, named with Velox's process id and start time) is the fallback.

## 29. The Wi-Fi pop-up in Auto, slow links, one speed (v0.1.16)
- `route_join` (hotspot) always lets the phone ask the user: if it can't see the hotspot, it opens Android's Wi-Fi pop-up (over Velox, or over any app with "Display over other apps") and posts a banner that opens it.
- `route_wait {sid}`: phone → PC when the pop-up is up. The PC then waits for the answer instead of its usual limit (3 minutes at most, a hidden safety net); Stop still works.
- `route_failed.declined`: the user closed the pop-up, the screen was off, or no answer in 3 minutes. The PC goes on without the hotspot at once, doesn't try again, and doesn't count it against the hotspot (only real failures bench a route).
- Screen off when the switch starts: no pop-up, no wait (`declined`).
- Measuring: after sending stops, the sender waits up to 20 s for the receiver's count (queued data on a slow link takes time); if it never comes, it counts what it sent minus ~8 MB of socket buffers per stream. Downloads count what arrived even when a stream ends badly.
- `done.active` / `done.setup`: the receiver's clock starts at the first byte of data; its active time becomes both devices' speed, and route setup time is shown on its own.
- One-route tests: the card says "Speed test · <route>" (no "fastest") and compares with the other routes' earlier results.

## 30. The golden rule for manual routes, honest labels (v0.1.17)
- **A route picked by hand is obeyed.** Before every transfer (any size) the sender sets it up through any connection there is (router, hotspot, Wi-Fi Direct); Bluetooth only when there is none. No silent fallback, no mid-transfer switch prompt, no auto test while a route is picked.
- `route_want` from a phone to a PC with a manual route: the PC builds it; if it can't, it replies **`route_ask`** `{failed, text, options:[{key, label, detail, enabled, star}]}`. Keys: the other two routes (`router`/`direct`/`hotspot`), `test`, `retry`, `cancel`. The ⭐ is the suggestion: the current link if it measured ≥35 MB/s; else the fastest recorded route (or the router); with no records, the router, or `test` for a job over 1 GB.
- The phone shows the question (and a silent heads-up) and answers with `route_want {bytes, force:<key>}`. The PC replies `route_active`, `route_none` (router), another `route_ask` (that choice failed too), or **`route_abort`** (cancel; the phone cancels the transfer).
- A PC sender, and a phone sending to a phone, ask on their own screen the same way. The choice counts for that transfer only: the next one tries the picked route first.
- `update_please {ver}`: the newer device tells the older one to update. A PC shows its update bar (opens Releases); a phone posts a silent notification that opens Releases. Between phones the newer one also sends its own installer.
- `test_stop` stops every measurement on the phone at once (also the hotspot leg the PC asked for).
- Auto: before a job over 1 GB with no Wi-Fi Direct or hotspot result yet, a sprint test runs first (8 streams, 2 s each way per route).
- Measuring: test streams use a 1 MB send queue (slow links drain in a second or two); a slow first round (<15 MB/s) ends a deep test with no 16-stream round. A link that gives nothing on its warm-up gets 3 s to settle and one more try.
- Route labels follow the real network: a phone on a PC's hotspot that reaches the PC at its router address is on the **Hotspot**.

## 31. Live setup, the menu shows the truth, catching up after being apart (v0.1.18)
- Setting up a picked route shows a live card ("Setting up Wi-Fi Direct… 8 s") with **Choose another route**. After 15 s (or the tap) the setup stops and the question opens. While the phone shows the Wi-Fi pop-up, it waits for you instead.
- `route_setup {route}`: PC → phone when the phone's send needs the PC to set up its picked route (the phone shows the card). `route_skip`: phone → PC, "Choose another route" tapped.
- What you choose in the question **becomes your pick** (synced with `route_state.mset`), and "Back to router" with a picked route makes Router the pick: the menu never shows a route that isn't in use. Auto stays Auto.
- PC Wi-Fi switched off: Velox turns the radio on before Wi-Fi Direct and back off afterwards. Windows' "radio is off" join error never falls back to netsh. A radio that can't be turned on (no card, disabled adapter, hardware switch, Windows said no) asks at once.
- A picked link that drops by itself gets one reconnect (with the card); if that fails, the next transfer asks.
- `xfer_sync {ids}` / `xfer_state {states:{id: cancelled|done|live|unknown}}`: on every reconnect, each side asks about its transfers with the other that aren't delivered (cards and "Continue?" records), before offering to continue. Cancelled or unknown there: cancelled here too (records and partial files deleted, "Cancelled on <device>" / "Can't continue: <device> no longer has it"). Done there: delivered here.

## 32. The countdown card and Skip (v0.1.19)
- Every route setup (a chosen route, and each route Auto tries) shows a countdown card: what it's doing ("joining the group"), a bar that fills up to the limit (Wi-Fi Direct 20 s, hotspot 30 s), the seconds left, and **Skip**. At 0, or on Skip, the setup stops: a chosen route opens the question; Auto moves to its next route, then the router. The countdown waits while the phone shows its Wi-Fi pop-up.
- `route_setup {route, ms, auto, title}` → phone (its send), then `route_step {text, left, ms, popup}` every second, then `route_setup_end`. `route_skip` ← phone.
- Your choice wins: a choice in the question (or a switch you agree to) stops any setup still running for that device first (a reconnect after a drop, say).
- Wi-Fi Direct and the hotspot share the PC's Wi-Fi card: one check (card present, not disabled) marks both unavailable in the question at once, and the hotspot fails in a second instead of trying. On the phone, Wi-Fi off marks both unavailable.
- A chosen link that drops while the card is unusable isn't reconnected; Velox says why.
- Labels: "(chosen)" for a route you picked, "(Auto)" for Auto's.

## 33. Wi-Fi switched off, fast drop recovery, chat edits, quitting (v0.1.20)
- The PC follows its Wi-Fi radio. Switched off by you while Wi-Fi Direct (or the hotspot) is the chosen route: the link check runs at once, and the countdown card says "This PC's Wi-Fi was turned off · turning it back on in 5 s [Skip]". At 0 Velox turns it on and rejoins. Skip: Wi-Fi stays off; with a cable the route becomes Router (chosen), otherwise "No route right now" until Wi-Fi is back on (then the chosen route carries on by itself) or you pick a route. Auto never turns Wi-Fi back on (it leaves Wi-Fi Direct and the hotspot out while it's off).
- A chosen route that drops goes straight back to being set up: no stop on the home Wi-Fi in between, no pauses, no "Back on the router" line. The link counts as dropped as soon as the connection over it breaks (or the radio goes off), not after two missed checks. Turning the radio on doesn't count against the countdown.
- Skip during a Wi-Fi Direct setup sends `p2p_end`, so the phone closes a group it finished creating after the Skip.
- Route menu: Wi-Fi Direct and Hotspot are greyed out (with the reason) while the PC's Wi-Fi card can't be used; a refused pick is said once.
- Beacon: a publisher Windows is still starting ("Created", "Waiting") is left alone (restarted only if still not started after a minute, or stopped, or the name changes).
- Messages carry their `id` everywhere (also in history). `msg_delete {id}`: you deleted your own message; the other device deletes its copy (queued while it's away). Received messages are deleted only on your side. A message resent after a reconnect isn't shown twice.
- Phone: swiping from recents doesn't stop Velox; the service notification ("Velox is running", ⚡ in the status bar) comes back if swiped away; Stop, or Back on the home screen → "Quit Velox?", ends it.

## 34. Velox shares itself; every road turns Wi-Fi on (v0.1.21)
- Port 47701 also answers a browser: a connection that starts with `GET ` gets the Android app (`/velox.apk`) or a small download page. No new port, no new firewall rule.
- The Windows build carries the Android app (the build puts it inside the .exe). "Get Velox for Android" (in Pair with QR): same Wi-Fi → one QR with the address; no shared Wi-Fi → the PC hotspot starts, a Wi-Fi QR joins it, then the address QR (`http://192.168.137.1:47701/velox.apk`).
- The newer PC's version bar also sends a phone the app as a normal transfer.
- Phone: Settings ▸ Share Velox: the same two QR flows (with this phone's own local-only hotspot when there's no shared Wi-Fi), or Android's share sheet.
- The Wi-Fi radio is checked twice a second (kept for as long as Velox runs), so a switch-off is always noticed.
- The Bluetooth road turns the Wi-Fi radio on before joining and stops on Skip / the countdown. After a drop, a PC with a cable gives the connection over it up to 3 s to come back before setting things up over Bluetooth.
- Beacon: every status Windows reports is logged; "Waiting" says so in the status line.

## 35. Keeping a fast link open, hotspot name, device identity (v0.1.22)
- **Idle rule.** If nobody lost internet because of the fast link, it stays open while Velox runs. If someone did (a PC with no cable on Wi-Fi Direct, or a phone with no other internet on the PC hotspot or a phone's group), it closes 5 minutes after the last transfer **or chat message**. For the last minute a card shows "<route> closes in N s to give <device> its internet back [Keep open]"; Keep open holds it until the next transfer or message ends. The route stays chosen; the next transfer sets it up again.
- `inet_q` (PC → phone) / `inet_a {ok}` (phone → PC): can the phone reach the internet with the link up (any network that is validated)? Asked every 20 s while a link is idle; no answer (older Velox) counts as online.
- `route_setup` may carry `button` (default "Skip"); the closing card uses "Keep open", and its tap comes back as `route_skip`.
- Phone ↔ phone: the phone that lost internet closes the link itself (same 5 minutes, same card).
- **PC hotspot:** Windows' own name and password (Settings ▸ Mobile hotspot), never renamed. 5 GHz first: Velox sets the band to 5 GHz for the session; if Windows refuses, it starts with the band on Any and says it may be 2.4 GHz. A hotspot already on but not set to 5 GHz is restarted on 5 GHz (devices on it drop for a few seconds); if that fails it comes back as it was. Your band setting is put back afterwards.
- **"Already on the PC hotspot"** is matched by the network's **name**: every Windows hotspot is 192.168.137.1. A phone on another PC's hotspot doesn't use it, and the reason says so.
- `hello` carries `hw` (a hash of the device's hardware identity: Windows' per-publisher system ID or MachineGuid; Android's ID for the app) and `enc: 0` (encryption capability, for a later build). A hello whose `hw` matches an offline device with another ID replaces that entry (reinstalled). Settings whose saved `id_hw` doesn't match this machine came from another device: a new ID is made.
- No speed test before a transfer any more; with no record for a pair, jobs of 200 MB or more try Wi-Fi Direct. A transfer under 50 MB/s for 15 s shows "⚡ Slower than 50 MB/s [Run a speed test]" once (not for a chosen route, nor with under a minute left, nor when a fresh test already found the current route best). The test pauses the transfer on both sides and resumes it after.
- Receiver watchdog: accepted but nothing arriving for 10 s → "Waiting for X to start sending…" (logged), back to "Receiving" when data arrives.

## 36. Joining hotspots, directions, phone hotspots, updates (v0.1.23)
- **Join failures** count when Android refuses **or** times out. After 2, the phone skips Android's join screen: on Android 11+ it shows **"Save this network?"** (`ACTION_WIFI_ADD_NETWORKS`, asked once per name), waits up to 12 s for Android to join, then opens the Wi-Fi pop-up (the network is saved: no password). The password card shows in tests too. A refused scan while Velox isn't on screen ends the scan wait at once.
- `GET /velox-id` on port 47701 answers `{id, name}`. When Android hides the joined network's name, the phone asks who answers at 192.168.137.1; another device's ID → that hotspot isn't used, and the reason names it.
- **A hotspot that's already on** and set to Any is restarted on 5 GHz only when the phone, already on it, reports 2.4 GHz. A failed 5 GHz start is remembered per PC and router (or cable) for 7 days. A restart says so ("back on, now on 5 GHz").
- **Directions:** each route record keeps the last 3 results per direction (`ups` = PC → phone, `downs` = phone → PC). Auto compares the direction of the transfer, using those averages. `results_table` rows carry `pcToPhone` / `phoneToPc`. A one-route test never says "fastest".
- **Logs:** every test starts with `━━━━━━ Test N · HH:mm · <what> ━━━━━━` (the PC's numbers, mirrored to the phone). Collected logs mark the last one "(newest)"; "Both logs: latest test" keeps only it.
- **The phone's own hotspot:** `hello` and `linkinfo` carry `ap`, the phone's system-hotspot address. A PC whose connection comes from there labels the route "<phone>'s hotspot", stays on it in Auto, skips the PC-hotspot leg in "All routes" (stacking halves the speed), and says when it's on 2.4 GHz. A Wi-Fi-only PC gets a one-time tip about it.
- **Updates:** `apk_req` (older phone → newer device) sends the app as a transfer. The "is out" bars download the file itself (Android's downloader for the .apk; the PC fetches the .exe into Downloads\Velox).

## 37. The speed panel, what "fastest" means, Save first (v0.1.24)
- **Speed panel** (both apps): each route is a capsule with its icon, in its colour: **Router teal, Wi-Fi Direct violet, Hotspot deep orange**. Under it, a bar per direction, "PC → RM11" and "RM11 → PC", with device icons and names (long names end in …). One **FASTEST**, in yellow beside the winner, whose capsule is filled. During a test the panel follows the log lines (the same on both devices): done ✓, running ("measuring…", with its own lines in a box under it), next (dimmed). When the test ends the lines fold away; "Show what happened" reopens them. The full log is folded under "Show the full log", each line in its route's colour. No stream counts on screen (the debug log keeps them).
- **"Fastest" means** (Settings ▸ Speed tests): `stable` = the route whose slower direction is best (default), `avg` = the mean of both, `max` = the fastest figure (for Auto: in the direction the files go). It ranks FASTEST and Auto's choice. `pref_sync {key:"fast_metric", value}` sends a change to the other device; `hello` carries `fm` and `fmAt`, and the one set last wins on connect.
- **Router naming:** "Router (RM11's hotspot)" (PC) / "Router (this phone's hotspot)" (phone) when the shared network is the phone's own hotspot. "All routes" is the label of a test of all three.
- **Save first:** on Android 11+ with Velox on screen, joining a hotspot starts with Android's "Save this network?" (every time). Saved → Android joins at once; "already saved" → 5 s to see whether Android joins; Cancel or 10 s without an answer → the automatic way, then the Wi-Fi pop-up.
- Copied logs tag each line about a route `[Router]`, `[Direct]` or `[Hotspot]`. Both headers show the version ("0.1.24 beta").

## 38. Memory-safe sending, fair tests, Wi-Fi Direct timing, clean starts (v0.1.25)
- **Pieces** (`chunk` in `offer`) are 1 MB (small files) or 2 MB; resumed transfers keep their old size. Streams × (piece + 256 KB) stay within ~64 MB (a quarter of the app's memory on small phones). Files are read and written in 256 KB slices. On OutOfMemoryError a stream puts its piece back, ends with the normal end marker, and the others finish the job.
- **Streams:** 8 by default (4 on 2.4 GHz). A deep test tries 16 only when both devices' links are Wi-Fi 6/7, 5/6 GHz and ≥ 640 Mbit/s (a PC on a cable counts as strong); the first round is "warming up" (not counted), then 8 → 16 → 16 → 8; 16 is kept above +5%. The Lab settings `lab_streams` / `lab_chunk_mb` are ignored.
- **Wi-Fi Direct between phones:** the first way gets at most 15 s and always leaves ~15 s for the other way (setup limit 30 s). `p2p_join.ms` is the host's time left minus 2.5 s, so the joiner answers before the host gives up. Hosting waits 2 s after a cancelled join or removed group; a router-channel `createGroup` that fails with internal error or busy is tried once more after 2 s. A phone whose Wi-Fi is already on the other phone's group (as ordinary Wi-Fi) uses that link. "Save this network?" is never offered for `DIRECT-` names.
- **Same router:** the other phone's router address (from discovery, seen in the last 90 s) is on this phone's router network and answers on 47701. The router test measures that address directly; a skip is logged as `Router: skipped (<why>)`.
- **Clean start:** a test closes every link with other phones on both sides (picked routes too), moves the control connection back to the router (dialling the router address), and pauses 1.5 s after closing anything. An All routes test does this before each route.
- **Chat:** consecutive status notes fold into one line (both apps); the newest shows, live while under 15 s old at the end of the chat.

## 39. New fields, one join pop-up, moving a transfer (v0.2.2)
All fields are optional: an older Velox ignores them.
- `offer.title`: the batch's name as the sender shows it (the folder, or "first file + 2 more").
- `pause.moving` ("Wi-Fi Direct"): the pause is Velox moving the transfer to that route, not the user's. The next `pause {on:false}` or resume clears it.
- `route_hold {ms}` (phone → PC): the phone is moving its whole Wi-Fi onto the PC's hotspot ("Leave your router"), so the PC keeps the hotspot open for up to `ms` (4 min) while the phone is between networks. It ends when the phone connects over the hotspot.
- `route_state.mat`: when the route was picked by hand (ms). After being apart, the newer pick counts on both devices.
- Discovery `q: 1`: every device answers at once, also one that is keeping quiet to save battery. Sent every 5 s while the home screen is showing, and when a device's network changes.
- Result entries carry `state`: `ok`, `no_data`, `not_set_up`, `impossible`, `skipped`, `stopped`. Only `ok`, `no_data` and `not_set_up` count for Auto.
- `p2p_ready.asked`: the channel (MHz) Android accepted for the group, 0 if it refused the question. A group that landed elsewhere after a refusal says nothing about whether the phone can host on the router's channel.
- **Joining:** about 10 s quietly in memory; then the pop-up, with no countdown, until the phone is on the network or someone presses Skip/Cancel on either device. A failure is reported only then.
- **"Leave your router for this transfer?"**: asked when the phone is on the router and the PC's hotspot at once, on different channels, with 1 GB or more left, under 40 MB/s. After the transfer the phone goes back to the router.
- **Windows, one Velox at a time:** the running one writes its version to `running.txt`. Opening the same version shows its window; a newer one asks it to close and takes over.

## 40. The file comes first, moving next to the router, shared questions (v0.2.3)
All fields are optional: an older Velox ignores them, but both devices need 0.2.3 for the new behaviour.
- **Join waits:** `join_wait {ssid, on, hb, wid}`. `on:true` is repeated every 3 s while the joining device waits (`hb`), `on:false` is repeated a few times. No heartbeat for 10 s (45 s with an older Velox) clears the line. It also goes when a link, a test step, a result, a test end or a file from that device arrives.
- **Wi-Fi Direct:** `p2p_join` and `p2p_ready` carry `freq` (the group's exact channel, MHz) so the joining phone searches only there; the QR code has it as `df`. No group after 14 s → the phone joins the group as ordinary Wi-Fi (`p2p_joined.wifi`). `quiet` on `p2p_join` / `lohs_join` / `route_join`: never show anything to the user for this join.
- **Moving a file:** a file starts over the router. `route_want {bytes, force, bg, quiet}` asks the PC to set a link up next to it; it answers `route_active` or `route_none {reason}`. The sender then ends its streams (`xfer_stop {again: true}`) and offers the same job again on the new link; only missing pieces are sent. `xfer_note {xfer, text}`: the line on the card.
- **When a picked route fails:** two tries, then the fastest other route nobody goes offline for, then the router. No question stops the file.
- **Questions in both chats:** `swq_show {sid, xfer, route, text, short, sound, opts: [[key, label]]}`, `swq_answer {sid, key}`, `swq_done {sid}`. The first answer counts; keys are `yes`, `one`, `auto`, `no`.
- **Idle links** close 5 minutes after the last file or message, whoever has internet. `picking {on}` holds that clock while a file picker is open (10 min at most). This replaces section 35's idle rule.
- **Direct link over the router (TDLS):** `tdls {on, ip, say}` asks the phone for a direct link to `ip`; `tdls_a {ok}` is its answer when `say` is set. Between two Android devices it's on from the moment the chat opens.
- **Tests:** `test_line` / `race_progress` carry `run`, `no` (a line that comes twice counts once), `left` (seconds) and `late` (kept while the connection was down: never starts a test on screen). `race_share`, `race_result` and `test_end` carry `mid` and are sent twice, counted once. The speed sink takes `run`: one clock for all its streams. Result routes may carry `host`, `ways: [{host, ok, up, down, why, state}]`, `same` (the same link was measured under another route); `state: not_tried` is not a failure. `hint`: one line for the card.
- **PC and PC:** `pchs_host {test}` / `pchs_hosted` let either PC host, `pchs_left` confirms that the joined PC has left. A PC's `linkinfo` has `cable` (Mbit/s, 0 without one).
- **Hotspot ownership is by name:** "Velox-…" was opened by Velox and is closed by Velox (after a crash: at the next start). Any other name is the user's own and stays.
- **Windows right-click menu:** `HKCU\Software\Classes\*\shell\Velox.Send` (and `Directory`), written at every start with the running exe, taken out at Quit if it still points to it. `Velox.exe --send <path>` drops the path in `%LocalAppData%\Velox\send` and signals the running Velox.

## 41. Keys, the question, locked passwords (v0.2.4)
- **Keys:** every device makes one P-256 key pair and keeps it (on Android in the app's private storage and never in a backup, on Windows locked with DPAPI). Public keys travel as 64 raw bytes (x, y), signatures as DER ECDSA over SHA-256, all in Base64.
- **Meeting:** `hello` carries `pub` and `cm`, a promise: SHA-256("velox-commit" + device key + throwaway key + 16 random bytes). Each side answers the other's hello with `auth {e, n, s}`: the throwaway key, the random bytes and a signature over "velox-auth" + its own three values + the other side's promise. A side that doesn't match its promise or signature is closed.
- **The code:** both sides sort the two halves by device key; the first four bytes of SHA-256("velox-meet" + first + second), modulo 1,000,000, are the six digits on both screens. The shared key is HKDF-SHA256(ECDH, salt = that hash, info "velox-key").
- **The gate:** a device that isn't accepted may only send `ka`, `ping`, `pong`, `name`, `knock`, `gate`, `qr`. `knock {what}` asks to be let in; the answer is `gate {s: asked | open | no}`. `gate open` carries `about`: what only accepted devices are told (`hw`, `auto`, `fm`, `fmAt`, `card`). Sending something to a device accepts it on the sender's side. After 30 days without a connection the question comes again. "Not now" holds for 10 minutes.
- **QR:** the code has `k` (a token) and `f` (the first 8 bytes of SHA-256 of the key). Scanning sends `qr {k}`: accepted on both sides.
- **Passwords:** `p2p_ready`, `p2p_join`, `lohs_join`, `lohs_ready`, `hotspot_join`, `pchs_join`, `route_join` and the like carry `lock` instead of `pass`: 12 bytes nonce + AES-256-GCM + 16 bytes tag, with the shared key and the additional data "pass".
- **An older Velox** sends no `pub`: it's asked about when it first wants something, and remembered by its ID. Over Bluetooth it's told to update and gets no password.
- **Bluetooth:** the beacon's version byte is 2. Writes are `[0x10][more: 0/1][piece]`; the pieces together are `1` + promise, `2` + device key + throwaway key + random + signature, or `3` + locked JSON (additional data "ask"). A read gives `0x91` + the same four parts, `0x92` + locked JSON ("answer"), or plain JSON with `id` and `name`. Requests: `hi`, `join`, `direct`, `end`, `smart`, `msg` (a message in pieces, no link needed), `call {ip}` ("I hear you but can't reach you: call me").

## 42. Auto, offers and visits (v0.2.4)
- **`auto`** in `about`: this device's own best speeds per route, direction and role, used for a pair without a history. Both sides work out the same number; the sending device decides.
- **An offer on the file's card:** `offer_show {xfer, oid, text, opts}`, `offer_ans {xfer, oid, key}` (`always`, `one`, `stay`), `offer_done {xfer, oid}`. No answer needed: the file goes on. `always {on}` keeps the pair's "Always" the same on both.
- **The same file offered again** ends the attempt before it: the receiver closes the old streams, keeps the pieces and accepts.
- **Leaving the chat** on the device that made the link closes it; the one that joined leaves first, then the host closes. The pick goes back to Auto on both. `keep_route {route}` keeps one route for the pair ("" = none).
- **`clear_prefs`:** picks, "Always", the kept route and the speeds of this pair are forgotten on both.
- **`log_req {kind, save}`**, kind `new` (since the last copy), `all`, `hour`, `half` (12 hours), answered by `log_resp {v: 2, text}`. Lines about other devices are left out of `new` and `all`; how many is said.
- **A heard device that can't be reached** (the router passes broadcasts only): after three failed calls it's asked over Bluetooth to call instead (`call`).
- Sizes and speeds both count 1 MB as 1,000,000 bytes.

## 43. One file over two links, and dead ones (v0.2.5)
All of it is optional: an older Velox ignores the new fields and messages, and gets the old way (stop, park, offer again). A device can do it when its `hello.ver` is 0.2.5 or newer.
- **Tries:** `offer` carries `try`, a random number per attempt. The data preface carries `try` and `lane` (0 = the link the attempt started on, 1, 2, … = links that joined later). A stream with an old `try` is closed.
- **Changing over without a gap:** the sender opens streams to the new link's address with the next `lane` while the old ones run; all take their pieces from one list. At the first whole piece from a lane the receiver sends `xfer_lane {xfer, lane}`. Only then the older streams finish their piece and end. A lane without data is dropped (6 s without a byte, 45 s at most), and nothing has changed.
- **A lane dies while another runs:** the sender asks `xfer_have {xfer}`; the answer is `xfer_have_a {xfer, skip: [files], have: {file: [pieces]}}` or `{gone: true}`. What the dead lane sent and isn't there goes back on the list. A piece that arrives twice counts once.
- **The receiver ends a try:** `xfer_lost {xfer, try, why}`, at once or on the next connection. The sender closes that try's sockets (never only asks them to stop) and offers again.
- **No final word:** after 10 s the sender asks `xfer_there {xfer}`; `xfer_there_a {state}` is `saving`, `waiting` or `gone`. Only `saving` is waited for.
- **Dead connections:** no byte accepted for 5 s closes a lane (20 s if it has already carried pieces and the other device still answers on that address). At the end of a file, when everything is sent, 8 s without a new `progress` closes it.
- **The receiver's record** keeps every file of the transfer, finished ones included. A file number missing in an older record is looked up on the storage like in a new offer.
- `done` carries `whole`: the time from the first byte to the last, breaks included (`active` is the last stretch).
- `card.noJoin: 1`: this phone never gets into another phone's group with Wi-Fi Direct, so it has to host.
- `log_req` kind `hour2`: both devices of this chat, last hour. An older Velox is asked for `hour`; an older one's `new` gets `hour2`.
- Bluetooth `call` answers `{called: "ok" | reason}`.

## 44. Both sides know when one forgets (v0.2.5.1)
- **`forgot`** (no fields): "this device doesn't accept you any more". Sent on the connection where both keys were proven, before "Forget" closes it, or first thing on the next connection when the other device was away. Only to 0.2.5.1 or newer.
- The one that gets it drops its own acceptance (the chat stays), closes a fast link between the two, and answers **`forgot_a`**. A connection with a wrong key can't do that: it's answered and changes nothing.
- Until `forgot_a` comes, `gate open` from that device is old news and ignored. After it, both start as if they had never met: `knock`, question, `gate`.
- Both messages are allowed from devices that aren't accepted.
- **Bluetooth:** the locked `hi` carries `forgot: true` in the same case.
- **Accepted on both sides** means: this device accepts the other one, and the other one said `gate open`. Tests and picked routes need both. Files and messages always asked for both.
- **Test data** (connection kinds 3 and 4) carries `from`, the asking device's ID; the connection is closed when that device isn't accepted. An older Velox sends no `from`: it's allowed while at least one accepted device runs an older Velox. This keeps strangers from filling the line; it's no proof of who asks (the ID isn't signed there).
- **Leaving the chat** (changes section 42): on either device it asks and closes the link, not only on the one that made it.

## 45. One thing at a time, clean starts, receipts (v0.2.5.4)
Only between devices whose `hello.ver` is 0.2.5.4 or newer; an older one gets the old way.
- **The queue:** every device keeps a desk with one place. `turn_ask {id, kind: file|test|pick, since, what}` asks for the other device's place, `turn_a {id, ok, why}` answers, `turn_end {id}` gives it back. The asker takes its own place first; if the other device says no, it gives its own back at once (both or neither) and asks again after about a second. Who asked first (`since`, then `id`) goes first; one that waits for its *other* device lets later ones pass, for two minutes at most.
- `turn_ask` with `keep: true` every 5 s is the sign of life, and isn't answered. Without one for 30 s the place is free again, unless data, a test or a question for a tap is still going on there. After a break in the middle of a file the place is kept for 30 s.
- `why` is in words that are true on both devices ("the speed test needs a tap on P30 Pro"). `offer` to a busy device is still answered with `wait {why}`.
- **`test_wait {why}`** from a PC: the test this phone asked for waits, and for what. `why: ""`: it starts.
- **Clean start:** `clean_slate {n, why, hand, test}` before any change of route. `clean_ack {n}` at once, `clean_done {n, left: [words]}` when everything of Velox's is closed. `left` isn't empty: the route isn't set up, and says so. No ack in 3 s: the asker goes on alone. Without `n` (older): as before.
- **Receipts:** a message with `rid` is answered with `got {rid}` and counts once, however often it comes. The asker repeats it after 3 s without a receipt, four times at most.
- `p2p_ready` carries `no`, and `p2p_end {no}` closes only that group, never a newer one.
- `race_result` carries `tap` (seconds spent waiting for a tap) and `unclean` (why its numbers aren't kept).

## 46. The test copies like a file, who is up, whose turn (v0.2.5.5)
Only between devices whose `hello.ver` is 0.2.5.5 or newer. With an older one files and routes work as before; no speed test is run ("Update Velox on the other device first").
- **The speed test (`Copy.kt`, `Copy.cs`):** for each route and host the leader copies made-up data 10 s one way, then 10 s back, with the pieces, checksums, streams and buffers of a real file. Connection kind 3 (the other side receives) or 4 (it sends), with `{copy: true, run, from, no, chunk}`; on the stream then the same 20-byte heads and pieces as in section 8, without the storage.
- The **receiver** counts, from its first byte, how much arrives in each of the 10 seconds, and ends the run itself. `copy_live {run, back, s, v}` about four times a second (seconds so far, MB/s right now) moves the bar on both devices. `copy_end {run, secs: [10 numbers, MB], self}` is the result; `copy_q {run}` asks for it again. `self`: per cent of the time the receiver was busy with itself, not waiting for the network.
- **Result:** the first 3 s don't count, the mean of the other 7 does. Never longer, never again. **Not steady**, in this order: one second under half the middle one (`stall`); more than two over 25 % away from it (`jump`); the last three over 15 % away from the first three (`falling`, `rising`); a device busy with itself for over half the time (`self`). In a result: `odd_up`, `odd_down`, in `routes` and in each of its `ways`.
- **"It's up":** the host of a hotspot sends `lohs_up {ssid, ok}` once it's really open, over the link or over Bluetooth ("tell"). The joining device looks for it only then, sends `join_look {ssid}` every 3 s while it does, and may ask `hs_q {ssid}`, answered by `hs_a {up}`. `join_wait` carries `ms`, how long the question has been open. After the last `join_wait` the host waits 30 s more: after a tap the other phone is between networks and can't say anything. The host stays open while either comes in, 60 s at least when it hears nothing.
- `lohs_end` carries `no`, like `p2p_end`. `p2p_joined` and `hotspot_result` say how it was joined: `wifi` (ordinary Wi-Fi: that's a hotspot by name), `tapped`.
- **The queue:** `turn_ask` carries `age`, how long it has waited in ms. It counts instead of `since`: two clocks are never the same. `turn_end {id}` is said again every 2 s until `turn_end_a {id}` comes, 15 times at most.
- **Clean start:** `clean_slate` and `ka` carry `at`, the sender's clock. A request that was on its way for over 10 s, or older than the newest one, is refused: `clean_done {n, late: true}`. "No answer" is an outcome of its own: a file goes on; a test's result isn't kept when something was measured after it (asked again and answered before that: fine).
- **`busy {on, with}`:** what runs on this device begins or ends. To every other connected device, with the name only for accepted ones. Noted, not shown yet.
- **An app file from another device** is checked like GitHub's (package, key, name and number both newer), asked for or not. Only the one that was asked for, from the device that was asked, opens the installer by itself; only accepted devices are asked.

## 47. Questions, answers and signs of life (v0.2.5.6)
Only between devices whose `hello.ver` is 0.2.5.6 or newer.
- **An answer can get lost too.** A question with `rid` that has its receipt but no answer goes out again every 7 s, with the same `rid`. The one asked keeps its last answer of each kind (`p2p_ready`, `p2p_failed`, `lohs_ready`, `lohs_failed`, `p2p_joined`, `lohs_joined`, `lohs_next_a`) and sends it again, if it was given after the question; it never does the work twice.
- **`join_look`** and **`join_wait`** also go over Bluetooth ("tell") while the two have no link, so a host knows that somebody is still on the way.
- **`card.newLock: 1`**: this phone's group has a lock that older phones can't open. **`card.noNew: 1`**: this phone can't open one. Where the two meet, that kind of hotspot is left out; Android's own hotspot on the same phone isn't.

## 48. Real Wi-Fi Direct with a PC (v0.2.5.6, being tested)
Own files: `Wfd.cs`, `Wfd.kt`. **Its key is `wfd`**, never `direct`: with a PC, `direct` is a phone's network joined as ordinary Wi-Fi, a hotspot. In a test's lines it's called `P2P` (both sides read their numbers out of those lines); on every screen "Wi-Fi Direct".
- **`about.wfd: true`**: this device has it, switched on. **`wfd_on {on}`** when the switch is moved. Without it from both sides nothing below is sent.
- The PC leads; between two PCs the one where it was started. Every message goes over the router, which both keep.
- **`wfd_host {no, link}`** → `wfd_hosting {no, ok, ssid, pass, dev, mac, ip, freq, why, lines}`: open a group. `dev`: the name it shows over Wi-Fi Direct.
- **`wfd_join {no, link, ssid, pass, dev, ms}`** → `wfd_joined {no, ok, ip, gw, how, asked, freq, why, lines}`: join the leader's group. A phone uses name and password with Android's Wi-Fi Direct, and if that fails looks for `dev`. A join as ordinary Wi-Fi doesn't count.
- **`wfd_q {no}`** → `wfd_a {no, inet, ms, router, freq}`: is the internet still there over the Wi-Fi, and the router? Asked before, while joined, and 5 s into each direction.
- **`wfd_use {ip, link, freq}`**: the link was picked by hand and stays; files go to `ip`.
- **`wfd_end {no, link}`** → `wfd_ended {no}`: close your part.
- **What it is counts, never its address:** Windows may give it the hotspot's 192.168.137.x.
- In a result it's an entry with `route: "wfd"` and `ways` like the others. It never enters Auto's memory, the choice of the host, or "AUTO'S PICK".
- **`wfd_want {me}`** (v0.2.5.7): who hosts was picked by hand; `me`: the sender. Kept on both, and never changed by Velox. An older version ignores it.
- Since v0.2.5.7 a phone joins by looking for `dev` first; name and password only if that fails.
- A test of one route sets it up like a pick by hand, answers like "Current link", and leaves it open.

## 49. The Governor, hotspots and files (v0.2.5.8)
- **`gov {gov: {on, cls, bat, chg, ap}}`**, phone to phone, over an accepted connection, when it opens and when something changes (looked at every 30 s), with `seen`: has the sender got the other one's yet; if not, it's said again: `on` the switch as Velox was started with it, `cls` what the phone can do (0 weak, 1 most, 2 strong), `bat` and `chg` the battery, `ap` the address of the phone's own hotspot ("" when it's off). Without it, or with `on: false` from one of the two, both follow the rules of before. The rules: `GOVERNOR.md`.
- **`gov {act: true}`**: something was done with this device (a file, a message, a touch on the screen), at most every 20 s: the shared five minutes start again. **`gov {end: true}`**: five minutes are over, back on Auto.
- **`lohs_end`** from the one who joined carries `host`, the number of the hotspot it means. A host ignores a goodbye for an older one. `lock: true` with `pass`: it wasn't let in; `pass` is a fingerprint of the password it was given (never the password), so the host can write "yes" or "no".
- **`wait {why}`** is also the answer to an offer while the receiver checks what's already there, after Velox was started anew. The sender asks again, as always.
- **"Received" (`done`)** is said only once every file has been written out to the storage and has its real name.
