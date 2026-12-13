# Experimental OpenAI-compatible API server

[← Back to README](../README.md)

> **Status:** This is a working-tree implementation and is not included in the published v0.5.5 APK. It has not been
> compiled or run against the target model in this workspace. Do not rely on it for production use. The protocol tests
> and tool-history tests have been added but have not been run here; the target bundle's tool, image, and audio
> behavior still needs on-device verification.

## Start and secure the server

The server is manually controlled in **Settings → OpenAI-compatible API server**:

1. Generate an API key. It is displayed once; copy it before leaving Settings. Rotating it invalidates the previous
   key. Revoking it stops the service and removes the verifier.
2. Load a model in EdgeDeck, then start the server. Android displays an ongoing foreground-service notification with
   a Stop action. The service holds wake/Wi-Fi locks while active, which uses battery.
3. Configure a client with a base URL such as `http://<phone-ip>:8765/v1` and send
   `Authorization: Bearer <API key>`.
4. Stop the service when finished. The server does not start on boot and is not started automatically by the app.

The listener binds to `0.0.0.0:8765` on IPv4 interfaces using **plain HTTP**. Authentication does not encrypt
requests. A bearer key and prompts sent over any reachable interface can be observed by a network attacker. The app
shows a warning in Settings. Interface routing (including Tailscale reachability) has not been verified. Do not
expose this listener directly to the Internet; use a separately secured transport if remote access is required.

## Endpoints and model capabilities

| Method | Path | Behavior |
| :--- | :--- | :--- |
| `GET` | `/v1/models` | Returns the one model currently loaded in EdgeDeck; requires a bearer key |
| `POST` | `/v1/chat/completions` | Generates a completion against the loaded model; supports Server-Sent Events with `stream: true` |

For `model`, use `local`, the loaded model's id, or its display name. Requests cannot load or switch models. API
requests create transient conversations; they are not appended to EdgeDeck's chat or performance history, although
the inference runtime may update in-memory backend telemetry. Requests are serialized because EdgeDeck has one active
inference engine.

`/v1/models` returns the selected model and an EdgeDeck-specific `capabilities` object. `model_input_modalities`
and the `model_supports_*` fields come from LiteRT-LM's model inspection where available; an unknown model capability
is `null`. `api_input_modalities` reflects inputs available on the currently loaded engine, so an image or audio
modality is listed only when its encoder is enabled. `api_supports_tool_calls`, `api_supports_thinking_config`, and `api_supports_visual_token_budget` are true only when
ModelInfo confirms the corresponding support. JSON-schema output is an API/runtime feature and is reported
separately. Speculative decoding is reported as a model capability only; the API does not expose a request control
(`api_supports_speculative_decoding: false`). The API currently reports `api_supports_video_input: false` and
`api_supports_audio_output: false`.

## Chat completions

### Text and sampling

Text messages use `system`, `developer`, `user`, and `assistant` roles. `messages` must contain 1–128 entries, and
the final entry must be a user message or a tool result. The default system prompt from EdgeDeck settings is used
unless the request contains a system/developer message. Supported sampling fields are:

- `temperature`: 0–2
- `top_p`: 0–1
- `top_k`: 1–1000 (EdgeDeck extension)
- `seed`
- `max_tokens` or `max_completion_tokens`: 1–4096; defaults to EdgeDeck's configured value, or 512 when none is set
- `stream`: boolean; only one completion is supported (`n` omitted or `1`)

Custom stop sequences, nonzero presence/frequency penalties, log probabilities, legacy `functions` / `function_call`,
and `n` other than 1 are rejected rather than silently applied. Other OpenAI options are not implemented; unknown
fields are generally ignored.

### Function tools: manual round trip

Function tools are passed to LiteRT-LM with automatic tool execution disabled. When the model returns a tool call,
EdgeDeck returns it in the ordinary completion response (`finish_reason: "tool_calls"`) or as a tool-call delta in
the final SSE chunk. EdgeDeck assigns an OpenAI-style call id because LiteRT-LM 0.20.0's native `ToolCall` has no
call id. **EdgeDeck does not run the function or perform browser actions.** The API client is responsible for deciding
whether to execute a returned call and for sending its result back.

A client follow-up must include the assistant message with its returned `tool_calls`, followed by a `tool` message
for every call, each with the matching `tool_call_id` and result text. End that follow-up at the final tool result to
have the model continue from the tool output; send a later user message to start another turn. The server validates
call/result correlation and maps these messages to LiteRT-LM's model/tool history. It rejects a new user turn while
tool results are still outstanding. Tool calling is accepted only if ModelInfo confirms function-calling support for
the loaded model.

Supported `tools` entries are OpenAI-style `type: "function"` definitions with a name, optional description, and
object-valued JSON Schema `parameters`. Names must be unique and contain 1–64 letters, digits, underscores, or
hyphens. `tool_choice` accepts `auto`, `none`, `required`, or a specific function. EdgeDeck enables LiteRT-LM's
conversation constrained-decoding flag when creating a tool-enabled conversation, and forwards the selected choice
to the runtime. **Whether the target model actually emits usable calls or obeys a requested choice is not yet
verified.** If the runtime returns an undeclared function or fails a required/forced choice, the API returns an error rather
than presenting it as a successful tool call. `parallel_tool_calls: false` is unsupported (the model controls the
number of calls); OpenAI `strict: true` tool mode is explicitly rejected; omit it or set it to `false`.

### Image and audio input

Inline user media is supported only when the loaded model and its engine have the corresponding input encoder enabled.
Remote media URLs are never fetched.

- **Images:** use an OpenAI-style `image_url` part with a base64 `data:` URL. Accepted MIME types are JPEG, PNG, and
  WebP. The parser validates the declared type against the file signature. OpenAI's `detail` accepts `auto`, `low`, or
  `high`; LiteRT-LM exposes one visual-token budget for every image in a request, so `low` maps to 70 tokens and
  `high` to 1120 tokens. If relying on per-image `detail`, all images must use the same non-`auto` value; mixed or
  unspecified levels cannot be represented by the runtime and are rejected. The EdgeDeck extension
  `visual_token_budget` overrides per-image detail and accepts 70, 140, 280, 560, or 1120. It requires image input
  and an enabled vision encoder. It is accepted only when ModelInfo reports visual-token-budget support, and cannot
  exceed that inspected model limit. `auto` leaves the runtime default unchanged.
- **Audio:** use an `input_audio` part with `format: "wav"` and base64 `data` (a `data:audio/wav;base64,...` value is
  also accepted). An `audio_url` part is accepted only when its URL is an inline audio data URL. WAV must be mono,
  16-bit PCM at 16 kHz with a non-empty data chunk. Other codecs, sample rates, channels, and remote URLs are
  rejected.

The API currently has no video content part, even if model metadata reports video input. It also does not return
audio. The current input-size caps are 12 MiB for the full HTTP body, 8 MiB decoded media per request, 8 MiB per
media item, and 16 media items total. Base64 media counts toward the HTTP body cap. A message may contain up to 128
content parts and combined system/message text is limited to 262,144 characters. Output is capped at 4,096 tokens.

### Structured output and thinking

`response_format` supports `json_object` and OpenAI-style `json_schema`; the schema is passed to LiteRT-LM's
constrained JSON output. A JSON-schema `strict` boolean is validated but does not select a separate adapter mode.
A `thinking_config` EdgeDeck extension accepts `enable_thinking` and
`thinking_token_budget` (`-1` or 1–4096). Enabling it is accepted only when ModelInfo confirms thinking support.
These capabilities have not been exercised against the target bundle in this branch.

Generation times out after ten minutes. If a model is unloaded between server start and a request, the API returns a
service error. The request listener does not support chunked transfer encoding or `Expect` headers.

## Tailscale Funnel feasibility

**Funnel is not integrated and this API must not be described as Funnel-accessible.** These Tailscale issues were
still open when checked on 2026-12-11:

- [Tailscale issue #17071](https://github.com/tailscale/tailscale/issues/17071) requests Tailscale Funnel support
  on Android phones and TV boxes.
- [Tailscale issue #21719](https://github.com/tailscale/tailscale/issues/21719) reports TLS handshakes failing when
  `tsnet.Server.ListenFunnel` is used on Android because the Android LocalAPI certificate endpoint returns 404.

This does not establish a supported, secure phone-hosted Funnel path. The app does not configure Tailscale, TLS
termination, or a forwarding node. Direct tailnet reachability is also unverified. Do not expose the HTTP listener to
the Internet. A different relay/proxy architecture has not been selected or implemented.

## Implementation and validation status

- The foreground service is user-started and declared as `specialUse` in the Android manifest.
- The bearer credential is generated from 32 random bytes. SharedPreferences contains only a SHA-256 verifier.
- The HTTP parser rejects malformed and oversized headers/bodies; responses use OpenAI-shaped JSON errors and SSE
  chunks.
- Protocol and inference history tests are present, but they have not run. The current Arena workspace has no Java
  runtime, so Gradle cannot start here. A prior Pi build reached app Kotlin compilation, but its final test/build
  result was not captured.
- No on-device OpenAI client round trip, real tool invocation/result cycle, image inference, or audio inference has
  been verified for `gemma-4-E2B-it_Google_Tensor_G5`. LiteRT-LM 0.20.0 API availability is not proof that this exact
  bundle supports or successfully runs those capabilities.

[← Back to README](../README.md)
