# Security

Dost is a high-privilege phone control base. Its safety model is explicit
about what it can and cannot guarantee.

## Hard invariants (all approval levels)

- The agent can never tap, gesture, or inject keys into Dost's own windows
  (approval cards, settings, floating ball). While an approval card is up,
  all automated input on every display is frozen.
- The agent can never read Dost's own keys or pairing secrets through the
  tool surface: own-screen text is redacted (pairing code, pair-link token,
  webhook/relay secrets), own notifications are excluded, and shell access
  to Dost's data directory is refused. Secrets currently live in private
  SharedPreferences (allowBackup=false); Android Keystore storage is not
  implemented yet.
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
  risk confirmation. The own-data blacklist is defence in depth, not a
  boundary: at root tier a generic shell is effectively full-device access
  and no string blacklist can fully guard it; enabling it is the user's
  informed choice. Frequent shell uses will be promoted to controlled
  tools over time.
- Approval-card purpose/title text is agent-written and can misdescribe the
  action; the card always also shows the immutable tool name and target
  package, and marks truncated shell commands. Judge by those, not the
  headline.
- Agents may tighten the approval policy themselves
  (dost_downgrade_policy); only the user can loosen it, in the app.
- Prompt injection defense ultimately depends on the model and the approval
  policy; Dost constrains blast radius, it cannot make a fooled model safe.
- Screen-off background operation depends on vendor whitelists on Chinese
  ROMs and is not guaranteed on every device.
- Relay mode (v0.3) will require E2EE/mTLS and physical pairing confirmation;
  until then the relay endpoint must be https (plain http is refused) and
  the relay operator can still see traffic metadata and content in transit
  to the phone. Prefer LAN pairing or Tailscale.

## Reporting

Open a GitHub issue for vulnerabilities that are not actively exploitable
against other users; for sensitive reports, contact the maintainer first.
