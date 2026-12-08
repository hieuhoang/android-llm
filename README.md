# LLM Text

A Flutter app that runs local models using llamadart and llama.cpp. Select
Qwen3-0.6B Q8_0 for text and reasoning, or Qwen2.5-Omni-3B Q2_K, Q4_K_M or
Q8_0 for text, images and audio input. Omni's speech output is not supported by this runtime.
Omni is subject to the [Qwen Research License](https://huggingface.co/Qwen/Qwen2.5-Omni-3B/blob/main/LICENSE),
which permits non-commercial research/evaluation only unless separately licensed.
Enter a prompt and tap **Generate**. Previous prompts and responses are included
in later requests while they fit in the context window; the oldest turns are
removed as needed. Conversation history is kept in memory and is lost when the
app restarts. The conversation display retains older turns even when they no
longer fit in the model context. The **Enable reasoning** checkbox controls
thinking for each new Qwen3 request; it is disabled by default. Omni does not
support this reasoning mode. Generated reasoning is displayed,
but excluded from later requests, following Qwen's recommendation. A stopped
response may be retained as a partial turn; a turn with no final answer is not
included in later requests. Switching models retains conversation history; when
using the text-only model, earlier images and audio become labeled text
placeholders. Omni's **Load image/audio projector** checkbox is enabled by
default; turn it off for text-only requests to avoid downloading or loading the
projector. The change applies on the next generation and reloads the model.
Pending attachments must be removed or the projector re-enabled before sending.
Previous media becomes text placeholders when generating with the projector off;
re-enabling it does not restore that media to the model context.
The experimental **Low-memory image processing** option encodes images on
the CPU with model metadata, frees the projector, and reloads the model before
generation. This avoids keeping projector and language-model weights loaded
together, but can make image requests substantially slower, including follow-ups
that still contain earlier images. Turn it off for audio input.
GPU offloading, if enabled, applies to the
language model, not the projector stage. Peak memory savings and image
quality have not been comprehensively verified. Turn the option off to use the
existing projector path; it is off by default.
**Clear conversation** clears both the display and
model context without unloading the model. The prompt field is cleared after
each attempt.

**Enable offline agent** gives Qwen3 and Qwen2.5 Omni experimental local
date/time and calculator tools. The calculator supports addition, subtraction,
multiplication and division of two numbers using double-precision
floating-point arithmetic. Its result is shown separately from the model's
answer.
Tool use is on by default, limited to three rounds, and the final reply appears
after the agent finishes rather than streaming. The model may not reliably
choose or use the tool, or accurately repeat its result; check the separately
displayed calculator result. Once the model is downloaded, the agent and its time
tool work without internet.
Omni agent turns can include images and audio when the projector is enabled;
tool use with media may be unreliable and requires additional memory.

On Android, the agent can send a WhatsApp message to an international phone
number. Use **Set up WhatsApp accessibility** to enable **WhatsApp message
sender** in Android's accessibility settings. The service can read WhatsApp
screen content and is used only while a send is pending. Android may require
allowing restricted settings for a sideloaded app before the service can be
enabled. The recipient and
message are shown for confirmation by default; the setting resets when the app
restarts. The app opens the installed personal WhatsApp app and presses Send only
if it can verify both the displayed recipient number and the message. If
WhatsApp displays a saved contact name instead of the number, verification fails
and the message is not automatically sent. WhatsApp UI changes may also prevent
sending. The app reports when Send was pressed, not whether the message was
delivered; check the WhatsApp chat before retrying an uncertain outcome.

On Linux, the agent can also request one Gmail send per turn. The app uses
the locally installed `gog` CLI and its configured default account and Gmail
authorization; it looks for `~/go/bin/gog` first, then `gog` on PATH. The
app must inherit any environment needed by the gog keyring, and sending
requires internet access. Check `gog auth status` and configure Gmail access
if needed. By default the agent can send without review. Check **Confirm before
sending Gmail** to review the sender, recipient, subject and body before sending;
this setting resets to unchecked when the app restarts. The send result appears
separately from the model's response. If the
result is uncertain, check Gmail's Sent folder before
retrying; the app never retries a send automatically. Closing the app during a
send can also leave its outcome uncertain.

On Android, the app connects to Gmail when an email is requested. It attempts
to restore the previous sign-in; Google may ask you to select an account or
grant Gmail send access when needed. This uses Google Sign-In and the Gmail API,
not Linux `gog` credentials. The same confirmation setting applies on Android.
A failed or uncertain send must not be
retried without checking Sent first. iOS Gmail and messaging are not
implemented.

For app maintainers: the public web OAuth client ID is in
`lib/google_gmail_sender.dart`. Its Google Cloud project must have the Gmail API
enabled and the `https://www.googleapis.com/auth/gmail.send` scope configured.
While the app is in Testing, accounts must be added as test users; public
distribution may require Google's OAuth verification. Register an Android OAuth
client in the same project for package `uk.co.hoang.hieu.llm_app` and each
signing certificate used to distribute the app. For the default debug key, get
its SHA-1 with `keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android`.
Never put an OAuth client secret in the app.

The Android build time and build type (`debug` or `release`) appear at the top of
the app. They identify the compiled APK, not subsequent Flutter hot reloads.

On Android, the app downloads models from Hugging Face using Android's Download
Manager, then stores them in its public app-specific media directory at
`Android/media/uk.co.hoang.hieu.llm_app`. The files are scoped to this app but
visible in shared storage. Each model's verified SHA-256 is stored beside it in
a `.sha256` file. Newly downloaded models and existing models without a
checksum sidecar are verified once; later modifications are not detected.
Legacy model files in the public Downloads folder are migrated into
app-specific media storage on use.
Qwen3 is 639 MB; Omni's model and optional shared projector total about 2.92 GB
(Q2), 3.64 GB (Q4), or 5.15 GB (Q8), and can exceed the tablet's available
memory. Lower quantization saves memory but can reduce quality; Q4 and Q8 need
substantially more memory than Q2. Downloads are retained when switching models,
and the Q8 projector is shared across all three Omni model quantizations. Its
Q8 label refers to the projector, not the language model. The system can
continue downloading while the app is closed. After
download, prompts and generation stay on the device. The screen stays on while
loading or generating; keeping the app in the foreground reduces the chance of
Android stopping it for memory pressure. Use **Stop** to interrupt loading or
generation. The models run on CPU by default. **Use GPU offloading** requests
Vulkan GPU inference on Android; the model reloads when this choice changes.
GPU support, memory use, and speed depend on the device; if loading fails,
disable GPU offloading to use the CPU. Conversation history is retained when
switching. The context is 2048 tokens for Qwen3 and 8192 tokens for Omni, with
up to 512 output tokens, and, when enabled, a
256-token thinking budget. The larger Omni context uses more memory. Longer
answers may be cut off; thinking mode can be slower.

On Linux desktop, models are stored in the application's support directory.
Incomplete downloads resume on the next attempt. Each model's SHA-256 checksum
is verified after download and the result is cached for later loads; an
existing model without a cached result is verified once. Later modifications
to a verified file are not detected by checksum verification.

Omni accepts selected JPG, PNG, GIF or BMP images, WAV, MP3 or FLAC audio files,
and microphone recordings. Selected media and recordings are copied to the
app's temporary storage for the current conversation and deleted when the app
closes normally. Longer audio and images consume context and memory.
**Downsize large images** is enabled by default and limits the longest edge to
1024 pixels while keeping the aspect ratio. Smaller images are left
unchanged. Larger images are saved as PNG using their first frame; the original
file is not modified. The setting affects newly selected images only.

## Run

The app uses the llamadart checkout in `third_party/llamadart`. Initialize it
after cloning:

```sh
git submodule update --init --recursive
```

The submodule points to a private llamadart fork based on version 0.20.1.
Cloning it requires SSH access to `hieuhoang/llamadart`. In an existing clone
that used the upstream URL, run `git submodule sync --recursive` before the
update command above.

```sh
flutter pub get
flutter run
```

flutter pub get
flutter build apk --debug
flutter run -d adb-R5GL92GHEST-fYjLTF._adb-tls-connect._tcp

flutter build apk --release
flutter run --release -d adb-R5GL92GHEST-fYjLTF._adb-tls-connect._tcp


Android, iOS and Linux desktop are scaffolded. Model storage is currently
implemented for Android and Linux. Run the Linux desktop app with
`flutter run -d linux`. iOS requires macOS and iOS 16.4 or newer.

## Test

```sh
flutter test
```
Linux
cd /home/hieu/workspace/github/android-llm.copy
flutter create --platforms=linux --project-name=llm_text_app .
flutter build linux
