# Dost

<p align="center"><img src="assets/logo.svg" width="220" alt="Dost logo"></p>

**Dost — your agent's friend on the phone. It does stuff.**

Dost (दोस्त, "friend" in Hindi/Urdu) is an open-source phone body for
personal agents. Read it the other way and it is also an instruction:
**do sth.** — do something. A friend who does things: not another agent,
but the hands, eyes, and guardrails any personal agent can reuse over MCP.

> Status: v0.1 in active development. Requirements are frozen; the four-layer
> refactor is underway on top of a proven fork skeleton.

## Why

Screen-control agents either hijack your main display or get blocked by apps.
Dost runs work on an isolated virtual display you can peek at, approve, or kill
at any time — while your phone stays yours.

- **Virtual display isolation** — apps run on a separate display with its own
  accessibility tree and precise node clicks; your main screen is untouched.
- **Three permission tiers** — accessibility (stock), Shizuku (ADB shell),
  root (uid 0). Every action runs at the lowest tier that can do it.
- **Approval cards** — sensitive actions pop a bottom card: 10s untouched means
  denied, touching extends to a 60s cap that refreshes per touch. Concurrent
  approvals stack and state the final goal of the whole chain.
- **State you can see** — control marquee, floating ball, preview window, and a
  persistent notification bound to real lifecycle. Leases auto-release
  everything if the model goes silent or disconnects.
- **Agent-neutral** — MCP tools follow the mobile-mcp naming core, with `dost_`
  prefixed extensions. Bring Muse, Gemini, or your own brain.

## Architecture

Four layers, one-way dependencies:

1. **Transport & MCP** — connection, pairing, sessions.
2. **Policy & Guardrail** — the single interception point: tiers, approval,
   leases, emergency stop. No tool call bypasses it.
3. **Capabilities & Drivers** — Tier 1/2/3 drivers behind one interface,
   virtual display, hardware, perception.
4. **Host Shell** — floating ball, preview window, approval cards, marquee.
   Pure view; holds no business logic.

## Roadmap

- **v0.1** — four-layer base, Tier 1/2, virtual display, approval stack,
  floating ball, lease discipline, Chinese input fallback, LAN pairing.
- **v0.2** — root controlled primitives + SurfaceControl streaming,
  camera/microphone perception with hardware-visible indicators.
- **v0.3** — E2EE self-hosted relay, full entry points (assistant, tile,
  widget, voice wake).

Full requirements (Chinese): [docs/REQUIREMENTS.zh-CN.md](docs/REQUIREMENTS.zh-CN.md)

## Security

Dost gives an agent real control of a phone. Read [SECURITY.md](SECURITY.md)
before installing. Hard invariants hold at every approval level: the agent can
never operate Dost's own windows, never read Dost's keys, camera/microphone
use is always visibly indicated, and the physical emergency stop always works.

## Credits

Built on the skeleton of [DroidPod](https://github.com/HyunSeob/droidpod) by
HyunSeob (MIT) — thank you. The `tsfunnel/` Go tunnel (Tailscale Funnel +
OAuth + MCP front door) is likewise derived from DroidPod under MIT and
rebuilt from source in CI; no prebuilt binaries are shipped in this repo. Design references: mobile-mcp, phone-agent,
Familiar, DroidClaw, MaaMeow. Not affiliated with OpenAI or its Dots agent.

## License

MIT
