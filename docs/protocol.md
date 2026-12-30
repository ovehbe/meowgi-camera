# Interface reference

## Local automation

The receiver listens on the Unix stream socket `$XDG_RUNTIME_DIR/meowgi-camera.sock`. If the runtime directory is unset it uses the app's state directory. Socket mode is 0600 and the server verifies the kernel peer UID. One UTF-8 JSON object per connection, terminated by LF, maximum request 16 KiB. The result is one line containing `{"ok":true,"data":…}` or `{"ok":false,"error":"…"}`. No HTTP API or remote capture command is exposed.

| Command | JSON request |
|---|---|
| `meowgictl status` | `{"op":"status"}` |
| `meowgictl recent --limit 12` | `{"op":"recent","limit":12}` |
| `meowgictl sessions` | `{"op":"sessions"}` |
| `meowgictl session DEVICE SID` | `{"op":"session","device":"DEVICE","id":"SID"}` |
| `meowgictl copy` | `{"op":"copy"}` |
| `meowgictl copy --files ID1 ID2` | `{"op":"copy","ids":["ID1","ID2"],"files":true}` |
| `meowgictl copy-session DEVICE SID` | `{"op":"copy-session","device":"DEVICE","id":"SID"}` |
| `meowgictl show` | `{"op":"show"}` |

Identifiers in this table are placeholders. Use values returned by `recent` or `sessions`. IDs are 32 lowercase hex characters. Recent items include `device`, `id`, `sid`, `seq`, `taken` in Unix milliseconds, `ext`, byte `size`, `sha` (SHA-256 hex), absolute `path`, and storage completion `done` in Unix nanoseconds. Read-only queries leave the clipboard untouched. Only stored IDs are accepted for copying. Desktop API calls never type or trigger paste.

```python
import json, os, socket
with socket.socket(socket.AF_UNIX) as conn:
    conn.connect(os.path.join(os.environ['XDG_RUNTIME_DIR'], 'meowgi-camera.sock'))
    conn.sendall(b'{"op":"recent","limit":1}\n')
    result = json.loads(conn.makefile('rb').readline())
    if result['ok'] and result['data']:
        print(result['data'][0]['path'])
```

The status response includes `camera` (chosen path), `camera_status` (display string), `live` (device ID or empty) and `microphone` (true while receiving PCM). Use the `phones` map in `meowgictl status` for paired phone IDs and names. The `connected` map contains live phone IDs and pending counts. Filter recent captures with `meowgictl recent --device DEVICE` or an optional `"device"` field on the JSON recent command.

## Local panel integration

Version 0.3 exports the receiver's tray actions on the signed-in user's session bus at `dev.meowgi.Camera.Receiver`, path `/dev/meowgi/Camera/Receiver`. The GAction group exposes `open`, `copy`, `folder`, `preferences` and `quit`, plus a disabled string-valued `status` action for the connection label. No image bytes, file lists, pairing codes or authentication tokens cross this interface. Any client with permission to use this session bus name can request those desktop actions. Keep unrelated untrusted clients off your desktop session.

The optional Wingpanel module watches for the receiver in a desktop session. It claims `dev.meowgi.Camera.Wingpanel` only after its menu is ready. The receiver then silences the generic AppIndicator. If the panel disappears, AppIndicator becomes active again. The login greeter never receives a camera indicator.

## Phone to computer, version 1

The desktop advertises `_meowgi._tcp` using Avahi and listens on TCP 47437, IPv4. The phone discovers services via NSD or uses a manually entered address. Discovery conveys no trust. Every connection uses TLS 1.2 or newer. This is a local desktop endpoint with an application-specific pinned certificate. Do not publish it to the Internet.

1. On first contact a probe reads the self-signed ECDSA certificate and disconnects. The phone checks certificate validity and its self-signature. Compare the first 20 hexadecimal SHA-256 characters with the code shown on the desktop. Full certificate SHA-256 is pinned before entering credentials into the connection.
2. Linux accepts five attempts during a 120-second pairing window opened locally. The `pair` hello includes `v:1`, `device`, `lane:"pair"`, `name` and an eight-character numeric `code`. Success consumes the code and returns a random 256-bit token as hex. Only its SHA-256 digest is persisted by Linux. Re-pairing replaces that device's access. Android stores the token, device ID, host and pin under app-private preferences with backup disabled.
3. Subsequent hellos include `v:1`, `device`, `token` and a `lane`. A successful response includes `ok:true`. Failed requests return `ok:false` and a short error when possible. The desktop never accepts an unauthenticated upload. Removing a phone on Linux also shuts down its open lanes.
4. Each JSON frame has a four-byte unsigned big-endian length and UTF-8 JSON object, capped at 16 KiB. Media bodies are raw bytes. Heartbeats use `op:"ping"` with the current `pending` count on control. Idle connections may be discarded after 25 seconds.

### Multiple destinations in 0.2

The pairing reply may include `computer`, the short desktop host name used only as a display label. Version 0.1 peers can omit or ignore this field. Trust and routing use the full pinned certificate digest. Each phone maintains separate control and media connections to every trusted receiver. Each receiver stores phone credentials independently.

For every capture, the phone snapshots its destination set and saves a private delivery record. Every successful receipt removes just the matching destination. Its gallery publication has its own receipt. Retried deliveries to unavailable mirrors use the original ID, timestamp and sequence. Neither the destination list nor gallery URI is included in the upload. A newly added mirror does not receive historical media. Only the primary is eligible for a fresh clipboard ticket, session clipboard command or explicit live stream.

### Control

An online single shot optionally issues `{"op":"arm","id":"…","action":"copy"}` or `paste`. The receiver records its monotonic time, control connection and paste target when applicable and returns a single-use ticket. Tickets are only held in memory. Delivery needs the same live control channel, device and media ID, a matching ticket and less than four seconds elapsed. Reconnection, timeout or replay reduces the operation to storage. Sessions bypass single-shot clipboard delivery.

An explicit `batch` operation includes a `session`, positive `count` and boolean `paste`. The desktop requires the full count for this device, uses capture order and offers a URI list. This command never enters the durable outbox.

### Photo and video lanes

On each lane the sender offers one item at a time. Photos use a warm connection. Video transfers can run concurrently on their own connection.

```json
{
  "op": "put",
  "id": "9a77e70689184b4597936970bee6f878",
  "ext": "jpg",
  "size": 5338156,
  "sha": "<64 lowercase SHA-256 hex characters>",
  "taken": 1798620000000,
  "session": "94b35ebbcb014d39807ceb7d687ad7dd",
  "stamp": "2026-12-30_14-32-08",
  "seq": 1,
  "ticket": ""
}
```

A single capture has an empty session and sequence 0. The desktop chooses all paths. A session's stamp comes from the phone's local clock. An existing folder gets a unique suffix. The desktop reserves the ID, sequence, digest and path in SQLite. The reply is either an existing receipt or `{"ok":true,"offset":N}`. The sender skips N bytes and sends the remaining `size-N` bytes. Incomplete transfers stay hidden as .part files. A wrong digest discards the partial data. Limits are 128 MiB for JPEG and 64 GiB for MP4, with an additional free-space check.

The receiver verifies byte count, file signature and SHA-256, sets capture mtime, performs a no-overwrite atomic rename, syncs the directory, commits the database and acknowledges `stored` (capture ID), `sha` and `result`. A retry after a lost receipt verifies the stored file again without a second clipboard event. The phone retires that receiver’s copy only after matching the ID and digest. Filesystem guarantees assume local durable storage. Keep the desktop state directory and capture root on trusted storage. A changed or missing acknowledged original is not silently overwritten.

### Live

The `live` hello includes `rotation` of 0, 90, 180 or 270. One producer owns the selected V4L2 device at a time. After the positive handshake the byte stream is Annex B H.264. The Android encoder supplies initialization data at keyframes and discards excess frames on congestion until a new keyframe. Linux invokes FFmpeg with explicit arguments, software decoding, orientation correction and YUV420P output. Idle read timeout is four seconds. Streaming has no disk queue. On a named Meowgi device the receiver uses a persistent V4L2 writer to keep the same dimensions between live frames and standby.

By default, changing lenses keeps the existing `live` connection, `stream` identifier and microphone state. During a camera change the phone sends Annex B filler data (NAL type 12) to avoid the idle timeout. From Android app 0.4.2, each lens gets a new encoder and input surface. The phone discards old callbacks and queued pictures, then resumes with the new encoder’s parameter sets and a keyframe. The dimensions and negotiated rotation stay fixed for this connection. When a different size or angle is required, the new encoder accepts frames from OpenGL ES for its entire lifetime. Otherwise it accepts frames directly from Camera2.

With **Restart webcam on flip** enabled, Android instead closes both media connections, opens the selected camera with a direct Camera2 input, negotiates a new `live` session with that camera’s rotation and restores the microphone only if enabled. Both paths use the same paired primary. The receiver needs no new protocol messages.

### Microphone in 0.4

Successful video negotiation includes a fresh random 128-bit `stream` identifier as 32 hexadecimal characters. Older receivers omit this field, so the phone continues silently. Older phones ignore the new field. The primary phone can open an additional pinned TLS connection with the normal v1 credentials, `lane:"mic"` and the matching `stream`. The receiver checks the authenticated device ID and current video session, its own audio preference and exclusive ownership of the mic lane. It creates the audio source before returning `ok:true`. Only then does the foreground phone open AudioRecord.

After acknowledgement the stream is raw signed little-endian mono PCM16 at 48000 Hz, 1920 bytes per 20 ms block. Video and audio use separate sockets and buffering. No media clock synchronization is negotiated. When the mic lane ends, the desktop sends local silence to the existing source. Ending the video invalidates the stream ID, disconnects any mic lane and removes the source. The microphone has a two-second read timeout. Network loss can trigger a fresh negotiation while the user keeps live mode enabled. There is no audio playback, file, retransmission queue or API to turn on a phone sensor remotely.

## Trust boundaries

This is a private preview for a dedicated phone on a trusted LAN. A paired device is allowed to send media, occupy disk, request clipboard changes, initiate live streams and request the configured paste chord. Revoke lost devices from the desktop. Keep strangers off the network and the phone unlocked only while in use. Automatic paste is a best-effort X11 convenience. It cannot authenticate a particular chat field. Treat command aliases as local controls reachable by other apps while the viewfinder is open. For higher assurance, disable paste. No remote scripting, external relay or analytics are built in.
