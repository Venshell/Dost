<p align="center">
  <img src="assets/logo.svg" width="220" alt="Dost logo">
</p>

<h1 align="center">Dost</h1>

<p align="center">
  <strong>Your agent's friend on the phone. It does stuff.</strong><br>
  An open-source, agent-neutral phone body for personal agents — over MCP.
</p>

<p align="center">
  <a href="https://github.com/Venshell/Dost/actions/workflows/ci.yml"><img src="https://github.com/Venshell/Dost/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-blue.svg" alt="License: MIT"></a>
  <img src="https://img.shields.io/badge/Android-9%2B%20%C2%B7%20arm64-3DDC84" alt="Android 9+ · arm64">
  <img src="https://img.shields.io/badge/MCP-Streamable%20HTTP-8A2BE2" alt="MCP Streamable HTTP">
  <img src="https://img.shields.io/badge/status-v0.1%20MVP%20candidate-orange" alt="Status: v0.1 MVP candidate">
</p>

<p align="center">
  <a href="#quick-start"><strong>Quick start</strong></a> ·
  <a href="#what-can-it-do">What can it do?</a> ·
  <a href="#permission-model">Permission model</a> ·
  <a href="#architecture">Architecture</a> ·
  <a href="#security">Security</a> ·
  <a href="#roadmap">Roadmap</a> ·
  <a href="README.zh-CN.md">简体中文</a>
</p>

Dost (दोस्त, “friend” in Hindi/Urdu) gives a personal agent hands, eyes, and
guardrails on a real Android phone. Read the name the other way and it is also
an instruction: **do sth.** — do something.

Dost is **not another agent and does not bundle a model**. It is the reusable
phone-side body that an MCP-capable agent can pair with: read screens, operate
apps, reply to notifications, and work on an isolated virtual display while
the user can see what is happening, approve sensitive actions, or stop it.

> [!WARNING]
> **v0.1 is an MVP candidate in active development, not a stable release.**
> There is no stable prebuilt APK yet; build from source and read
> [SECURITY.md](SECURITY.md) before pairing an agent with a phone that holds
> accounts you care about. A dedicated or spare phone is the safest way to try
> it.

## What can it do?

Once paired, ask your agent in ordinary language. What it can complete depends
on the apps, accounts, permission tier, and approval policy on the phone.

| Ask your agent | What Dost makes possible |
| --- | --- |
| “What did I miss while I was away?” | Read and summarize recent notifications. |
| “Reply that I'll be ten minutes late.” | Reply through a notification's inline-reply action when the app offers one. |
| “Open the calculator and work this out.” | Launch apps, read the accessibility tree, tap precise nodes, type, swipe, and verify the result. |
| “Check this app without taking over my screen.” | Run it on a separate virtual display with its own tree, input, screenshot, and preview window. |
| “Show me before you send or pay.” | Route sensitive actions through an on-phone approval card under the policy you chose. |
| “Tighten your own permissions while I'm driving.” | Let the agent downgrade its approval policy; only you can loosen it again in the app. |

## Why Dost?

Most phone-control setups force a bad trade: either the agent hijacks the
screen you are using, or a desktop process has to stay attached over ADB.
Dost is built around a different set of defaults.

- **A body, not a brain** — bring Muse, Gemini, Claude, OpenCode, or another
  MCP client. Dost stays neutral about which model thinks.
- **Virtual-display isolation** — with Shizuku, apps can run on a hidden
  display instead of the main screen. You can peek through a floating preview,
  take over, hand control back, or destroy the session.
- **Least privilege by design** — Accessibility, Shizuku, and root are separate
  tiers. Tools declare the tiers they may use, and the lowest available tier
  wins.
- **Approval where the risk is** — Strict, Balanced, and Autonomous policies
  decide when an action needs a card. Untouched cards deny by default; while a
  card is up, automated input is frozen across displays.
- **Visible state, not vibes** — a floating ball, control marquee, preview
  window, and persistent notification reflect real lifecycle state. Leases
  release control when an agent finishes, goes silent, or disconnects.
- **Phone-native details** — compact accessibility trees before screenshots,
  node-level clicks, Chinese/Unicode input fallbacks, notification replies,
  sensitive-app guardrails, and self-healing keep-alive paths for hostile ROM
  background policies.

## Quick start

### Requirements

- An **arm64 Android 9+** phone. Main-screen screenshots require Android 11+.
- A [Tailscale](https://tailscale.com) account for the supported remote path,
  with MagicDNS, HTTPS certificates, and Funnel enabled for the tailnet.
- An MCP client that can connect to a remote **Streamable HTTP** server, using
  OAuth or a bearer token.
- Optional: [Shizuku](https://shizuku.rikka.app/) for the virtual display and
  Tier 2/3 capabilities. Root is not required to start.

### Build from source

You need JDK 17, the Go version declared in [`tsfunnel/go.mod`](tsfunnel/go.mod),
and an Android SDK with platform/build-tools 36. Point Gradle at the SDK with
`ANDROID_HOME` or `local.properties`.

```bash
git clone https://github.com/Venshell/Dost.git
cd Dost

# Build the embedded Go tunnel for Android/arm64.
mkdir -p driver/src/main/jniLibs/arm64-v8a
(
  cd tsfunnel
  CGO_ENABLED=0 GOOS=android GOARCH=arm64 \
    go build -trimpath -ldflags="-s -w" \
    -o ../driver/src/main/jniLibs/arm64-v8a/libtsfunnel.so .
)

# Build the debug APK.
./gradlew :app:assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Install it
on the phone, then follow the in-app onboarding.

### Pair an agent

1. Choose a permission tier and grant only what that tier needs.
2. Sign in to Tailscale in Dost and wait until the Funnel endpoint is ready.
3. Copy the **connection prompt** from Dost and give it to your agent. It
   contains a one-time pairing link that expires in 15 minutes.
4. Approve the pairing card on the phone. The agent receives the MCP URL and
   its own access token; never paste that token into a public issue or log.
5. Verify the connection by asking the agent to call
   `dost_get_device_state` and `dost_get_policy` before it drives anything.

A good first task is deliberately boring:

> Open Calculator on my phone, calculate 123 × 456, and read back the result.

## Permission model

Dost separates **what the phone allows** from **when the user must approve**.
Both matter, and neither is delegated to the model's good intentions.

### Capability tiers

| Tier | Backend | What it unlocks |
| --- | --- | --- |
| **1 · Accessibility** | Android Accessibility + notification access | Main-screen tree/screenshot/input, app launching, notifications and inline replies. No Shizuku or root. |
| **2 · Shizuku** | Shizuku running as shell (uid 2000) | Everything in Tier 1, plus the virtual display, UI dump, Unicode input fallback, and optional shell tools. |
| **3 · Root** | Shizuku running as root (uid 0) | The highest-risk backend for capabilities that genuinely need uid 0, with stronger keep-alive. Dost does not silently fall back to root for ordinary work. |

### Approval policies

| Policy | Behavior |
| --- | --- |
| **Strict** | Write actions ask first. |
| **Balanced** *(default)* | Ordinary work proceeds; sensitive actions ask. |
| **Autonomous** | Actions run without approval cards, subject to the hard invariants below. |

An untouched approval card denies after 10 seconds. Touching it extends the
decision window in 60-second increments. Cards show the immutable tool name
and target package alongside the agent-written purpose, because a friendly
headline is not evidence.

Agents may call `dost_downgrade_policy` to tighten their own policy. They
cannot loosen it; only the user can do that in Dost.

## MCP tool surface

The current contract exposes **35 tools**. Names follow the mobile-mcp core
where a shared concept exists, with `vdisplay_*` for the virtual display and
`dost_*` for Dost-specific control and safety operations.

| Group | Tools |
| --- | --- |
| Device & policy | `dost_get_device_state`, `dost_get_policy`, `dost_downgrade_policy`, `dost_release_control`, `dost_ask` |
| Main display | `mobile_snapshot`, `mobile_screenshot`, `mobile_click`, `mobile_type`, `mobile_swipe`, `mobile_pinch`, `dost_clipboard`, `wait_for_node`, `mobile_press_button`, `mobile_list_apps`, `mobile_open_app`, `dost_open_url`, `start_intent` |
| Notifications | `dost_get_notifications`, `dost_reply_notification` |
| Virtual display | `vdisplay_create`, `vdisplay_status`, `vdisplay_open_app`, `vdisplay_tree`, `vdisplay_screenshot`, `vdisplay_click`, `vdisplay_swipe`, `vdisplay_type`, `vdisplay_key`, `vdisplay_wait`, `vdisplay_stop` |
| Optional Shizuku tools | `dost_shell`, `dost_ui_dump`, `dost_input_text` |
| Presence | `dost_set_floating_icon` |

The recorded client contract lives in [`contract/`](contract/README.md). If a
tool, event, or schema changes, the contract and both implementations must
change together; CI treats drift as a failure.

## Architecture

```mermaid
flowchart LR
    Agent["Personal agent<br/>any MCP client"]
    Tunnel["tsfunnel (Go)<br/>Tailscale Funnel · pairing · MCP front door"]
    Protocol["protocol<br/>routing · sessions · leases"]
    Policy["policy<br/>tiers · approval · guardrails"]
    Driver["driver<br/>Accessibility · Shizuku · virtual display"]
    Phone["Android apps<br/>main + virtual displays"]
    Shell["app-ui (Compose)<br/>onboarding · ball · preview · approval cards"]

    Agent -->|"HTTPS · Streamable HTTP"| Tunnel
    Tunnel -->|"sealed local link"| Protocol
    Protocol --> Policy
    Policy --> Driver
    Driver --> Phone
    Shell -. "state + user decisions" .-> Policy
```

The Android side is a Gradle multi-module project with one-way dependencies:

| Module | Responsibility |
| --- | --- |
| `:core-contract` | Pure-Kotlin tool definitions, tiers, risk levels, errors, and interfaces. |
| `:policy` | The single guardrail chokepoint: approval state machine, leases, emergency stop, and hard invariants. Pure JVM and unit-tested. |
| `:protocol` | MCP routing and session/lease handling. It cannot depend on `:driver`. |
| `:driver` | Accessibility, Shizuku, virtual display, screenshots, input, notifications, and keep-alive. |
| `:app-ui` | Kotlin/Compose onboarding, settings, floating ball, preview, and approval UI. |
| `:app` | The only assembly layer: dependency wiring and Android service hosts. |
| `tsfunnel/` | Go Tailscale Funnel, pairing, OAuth/token handling, and MCP front door, rebuilt from source in CI. |

That separation is intentional. A new tool should not be able to wander around
the policy layer just because it found a convenient driver call.

## Security

Dost gives an agent real control of a phone. The safety model is explicit
about both its invariants and its limits; read [SECURITY.md](SECURITY.md) for
the full version.

Hard invariants hold at every approval level:

- The agent cannot operate Dost's own windows, approval cards, settings, or
  floating ball.
- While an approval card is pending, automated input is frozen on every
  display, including the virtual display.
- Pairing secrets and Dost's own sensitive screen content are not exposed
  through the tool surface.
- The generic shell tool is **off by default**. At root tier it is effectively
  full-device access; enabling it is an informed user choice, not a harmless
  convenience switch.
- The physical emergency stop clears pending approvals, destroys the virtual
  display, and locks control until the user resumes.

Known limits are part of the design record, not fine print: prompt injection
cannot be solved by the phone body alone, background survival depends on the
ROM, the virtual-display preview is polling-based rather than native-rate
streaming, and the current relay path is not end-to-end encrypted. Prefer
Tailscale Funnel until the E2EE relay work lands.

## Roadmap

- [x] Four-layer Android architecture with a pure-JVM policy core
- [x] Main-display perception and control over MCP
- [x] Virtual display with preview, takeover, leases, and idle cleanup
- [x] Three capability tiers and three approval policies
- [x] Notification reading and inline replies
- [x] English, Simplified Chinese, and Korean UI
- [ ] Finish the v0.1 real-device acceptance pass and publish a signed APK
      with checksums
- [ ] Remove the legacy View UI after Compose overlay parity is proven
- [ ] **v0.2:** controlled root primitives, SurfaceControl streaming, and
      camera/microphone perception with hardware-visible indicators
- [ ] **v0.3:** E2EE self-hosted relay and the full entry-point set
      (assistant, tile, widget, voice wake)

Roadmap items are direction, not release-date promises.

## Documentation

Most design documents are currently written in Chinese; the code, contract,
and security model are the source of truth when they disagree.

| Document | Contents |
| --- | --- |
| [SECURITY.md](SECURITY.md) | Threat model, hard invariants, approval model, and known limits |
| [contract/README.md](contract/README.md) | The Go/Android contract and how recorded MCP output is updated |
| [docs/REQUIREMENTS.zh-CN.md](docs/REQUIREMENTS.zh-CN.md) | Product requirements and settled design decisions |
| [docs/REFACTOR-PLAN.zh-CN.md](docs/REFACTOR-PLAN.zh-CN.md) | Four-layer module boundaries and migration plan |
| [docs/UI-SPEC.zh-CN.md](docs/UI-SPEC.zh-CN.md) | Onboarding, approval cards, floating ball, preview, and motion |
| [docs/LEGACY-UI-REMOVAL.zh-CN.md](docs/LEGACY-UI-REMOVAL.zh-CN.md) | Conditions and order for deleting the legacy View UI |

## Development

Run the same core checks as CI:

```bash
(
  cd tsfunnel
  go vet ./...
  go test ./...
)

./gradlew :policy:test :protocol:test :app:assembleDebug
```

CI also checks that `:protocol` and `:policy` cannot reach into `:driver`, and
rebuilds `libtsfunnel.so` from Go source instead of trusting a committed
binary.

## Contributing

Device reports are especially valuable while v0.1 is being hardened. When
opening an issue, include:

- phone model, Android version, and ROM;
- permission tier and approval policy;
- connection mode;
- the tool or screen where behavior diverged;
- minimal reproduction steps.

Remove pairing links, tokens, notification content, and private screenshots
before sharing logs. For vulnerabilities, follow [SECURITY.md](SECURITY.md)
instead of posting exploit details publicly.

## Credits

Dost began from the skeleton of [DroidPod](https://github.com/HyunSeob/droidpod)
by HyunSeob (MIT), including the Go tunnel lineage that became `tsfunnel/`.
Thank you. Design references include mobile-mcp, phone-agent, Familiar,
DroidClaw, and MaaMeow; reference does not imply copied code or endorsement.

Dost is not affiliated with OpenAI or its Dots agent, Anthropic, Google, Meta,
or Tailscale. Product names belong to their respective owners.

## License

[MIT](LICENSE) © 2026 Venshell.

Third-party components, including Tailscale and Shizuku libraries, remain under
their own licenses.
