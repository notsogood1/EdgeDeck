# Experimental OpenAI-compatible API server

[← Back to README](../README.md)

> **Status:** This is an experimental working-tree implementation, not included in the published v0.5.5 APK. It
> has not been compiled, tested on Android, or validated with an OpenAI-compatible client. Do not rely on it for
> production use.

## Current implementation

The server is manually controlled in **Settings → OpenAI-compatible API server**:

1. Generate an API key. It is displayed once; copy it before leaving Settings. Rotating it invalidates the previous
   key. Revoking it stops the service and removes the verifier.
2. Load a model in EdgeDeck, then start the server. Android displays an ongoing foreground-service notification with
   a Stop action. The service holds wake/Wi-Fi locks while active; this uses battery.
3. Configure a client with a base URL such as `http://<phone-ip>:8765/v1` and send
   `Authorization: Bearer <API key>`.
4. Stop the service when finished. The server does not start on boot and is not started automatically by the app.

The listener binds to `0.0.0.0:8765` on all IPv4 interfaces using **plain HTTP**. Authentication does not encrypt
requests. A bearer key and prompts sent over any reachable interface can be observed by a network attacker. Which
interfaces Android routes to this listener—including a possible Tailscale VPN interface—has not been verified. The
app displays a warning in Settings. The server is not suitable for direct Internet exposure.

### Endpoints

| Method | Path | Behavior |
| :--- | :--- | :--- |
| `GET` | `/v1/models` | Returns the single model currently loaded in EdgeDeck; requires a bearer key |
| `POST` | `/v1/chat/completions` | Runs a text-only completion against the currently loaded model; accepts `stream: true` for Server-Sent Events |

For `model`, use `local`, the loaded model's id, or its display name. Requests cannot load or switch models. Supported
sampling fields are `temperature`, `top_p`, `top_k`, `seed`, `max_tokens`, and `max_completion_tokens`. Text-only
`system`, `developer`, `user`, and `assistant` messages are accepted. Multimodal message parts, tools/function calls,
custom stop sequences, constrained response formats, log probabilities, and multiple completion choices are not
implemented.

The listener limits a request body to 1 MiB, accepts up to 128 messages and 262,144 combined text characters, caps
generated output at 4,096 tokens, and times out generation after ten minutes. Requests are serialized through one
generation mutex because EdgeDeck has one active inference engine. The UI requires a loaded model before starting;
if it becomes unloaded before a request arrives, the API returns a service error. API requests create transient
conversations and are not appended to EdgeDeck chat history or performance history; the normal runtime may still
update in-memory backend telemetry.

## Tailscale Funnel feasibility

**Funnel is not integrated and this API must not be described as Funnel-accessible.** The following Tailscale issues
were both still open when checked on 2026-12-11:

- [Tailscale issue #17071](https://github.com/tailscale/tailscale/issues/17071) requests Tailscale Funnel support
  on Android phones and TV boxes.
- [Tailscale issue #21719](https://github.com/tailscale/tailscale/issues/21719) reports TLS handshakes failing when
  `tsnet.Server.ListenFunnel` is used on Android because the Android LocalAPI certificate endpoint returns 404.

This does not establish a supported, secure phone-hosted Funnel path. The current app does not configure Tailscale,
TLS termination, or a forwarding node. Direct tailnet reachability (separate from Funnel) is also unverified. Do not
expose the HTTP listener to the Internet. A different relay/proxy architecture has not been selected or implemented.

## Implementation notes and validation still required

- The foreground service is user-started and declared as `specialUse` in the Android manifest.
- The bearer credential is generated from 32 random bytes. SharedPreferences contains only a SHA-256 verifier.
- The HTTP parser rejects malformed and oversized headers/bodies; responses use OpenAI-shaped JSON errors and SSE
  chunks.
- Unit tests cover request parsing, response construction and output limits, but the suite has not run. Android
  foreground-service restrictions, notification behavior, network reachability, API-client interoperability, token
  revocation during an active request, and lifecycle behavior still need verification on a device.
- Current Gradle builds/tests were not run in this workspace because a Java runtime is unavailable.

[← Back to README](../README.md)
