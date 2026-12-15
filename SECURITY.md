# Security

Dost is a high-privilege phone control base. Its safety model is explicit
about what it can and cannot guarantee.

## Hard invariants (all approval levels)

- The agent can never tap, gesture, or inject keys into Dost's own windows
  (approval cards, settings, floating ball). While an approval card is up,
  all automated input on every display is frozen.
- The agent can never read Dost's own keys or pairing secrets. Keys live in
  the Android Keystore where possible.
- Camera and microphone use is always visibly indicated, macOS-style, bound
  to hardware callbacks the model cannot fake. Voice-wake hotword listening
  is indicated separately.
- The physical emergency stop (triple-tap ball / double volume key) always
  works: it destroys the virtual display, clears pending approvals, and
  locks until the user resumes.

## Approval model

Three policies: Strict (all writes ask), Balanced (sensitive asks, default),
Autonomous (all run). Untouched cards deny after 10s; touching extends to a
60s cap refreshed per touch. Screen-off timeouts return a distinct error so
agents do not retry blindly.

## Known limits

- A generic shell tool exists behind an off-by-default switch with explicit
  risk confirmation. At root tier, no string blacklist can fully guard a
  generic shell; enabling it is the user's informed choice. Frequent shell
  uses will be promoted to controlled tools over time.
- Prompt injection defense ultimately depends on the model and the approval
  policy; Dost constrains blast radius, it cannot make a fooled model safe.
- Screen-off background operation depends on vendor whitelists on Chinese
  ROMs and is not guaranteed on every device.
- Relay mode (v0.3) will require E2EE/mTLS and physical pairing confirmation;
  until then, prefer LAN pairing or Tailscale.

## Reporting

Open a GitHub issue for vulnerabilities that are not actively exploitable
against other users; for sensitive reports, contact the maintainer first.
