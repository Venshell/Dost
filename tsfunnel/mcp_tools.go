package main

// mcpInstructions is sent once at initialize; keep it within 150 words.
const mcpInstructions = "Dost drives a real Android phone. Read `dost_get_policy` before driving. " +
	"Input tools return `outcome`: `sent` (delivered once), `not_sent` (rejected before delivery; fix `error_code`/`hint`, retry) or `unknown` (may have been delivered: check the screen or `dost_get_device_state.last_actions`, never blindly resend). " +
	"Screens come as a compact tree, one line per node: `[node_id] Class \"text\" #res_id flags [l,t,r,b]`. " +
	"Input tools return the settled tree (`return_tree:false` skips it); do not call `mobile_snapshot` after them. " +
	"`node_id`s are valid only for the latest tree; an old one fails `stale_node` with a fresh tree. " +
	"Use `wait_for_node` instead of polling; `mobile_swipe` `until_text` finds off-screen items. " +
	"`mobile_type` replaces field text, reporting `value_before`. " +
	"`dost_reply_notification` answers without opening the app; an identical reply within 60s is refused unless `allow_duplicate`, and `operation_id` makes retries idempotent. " +
	"When done driving, call `dost_release_control` to turn the marquee off at once. " +
	"You may tighten approval yourself with `dost_downgrade_policy`; only the user can loosen it."

type toolSpec struct {
	action   string
	mutating bool
	screen   screenUse
}

var toolActions = map[string]toolSpec{
	"dost_get_device_state":  {"status", false, screenNone},
	"mobile_snapshot":        {"get_tree", false, screenRead},
	"mobile_screenshot":      {"screenshot", false, screenRead},
	"wait_for_node":          {"wait", false, screenRead},
	"mobile_list_apps":       {"list_apps", false, screenNone},
	"dost_get_notifications": {"get_notifications", false, screenNone},
	"mobile_click":           {"click", true, screenControl},
	"mobile_type":            {"type", true, screenControl},
	"mobile_swipe":           {"scroll", true, screenControl},
	"mobile_press_button":    {"global_action", true, screenControl},
	"mobile_pinch":           {"pinch", true, screenControl},
	// Sensitive: cards under BALANCED/STRICT (policy); mutating so a
	// read-only token cannot read the clipboard. No screen lease:
	// it neither reads nor drives the display.
	"dost_clipboard":          {"clipboard", true, screenNone},
	"mobile_open_app":         {"open_app", true, screenControl},
	"dost_open_url":           {"open_url", true, screenControl},
	"dost_reply_notification": {"reply_notification", true, screenNone},
	"dost_shell":              {"shell", true, screenControl},
	"dost_ui_dump":            {"ui_dump", true, screenControl},
	"dost_input_text":         {"input_text", true, screenControl},
	// Virtual-display tools drive a separate hidden display, so they take
	// no main-screen lease and show no indicator; they are still mutating,
	// which keeps them behind the phone:control scope.
	"vdisplay_create":        {"virtual_start", true, screenNone},
	"vdisplay_status":        {"virtual_status", true, screenNone},
	"vdisplay_open_app":      {"virtual_open_app", true, screenNone},
	"vdisplay_screenshot":    {"virtual_screenshot", true, screenNone},
	"vdisplay_click":         {"virtual_click", true, screenNone},
	"vdisplay_swipe":         {"virtual_swipe", true, screenNone},
	"vdisplay_key":           {"virtual_key", true, screenNone},
	"vdisplay_stop":          {"virtual_stop", true, screenNone},
	"vdisplay_tree":          {"virtual_tree", true, screenNone},
	"vdisplay_type":          {"virtual_type", true, screenNone},
	"vdisplay_wait":          {"virtual_wait_for_change", true, screenNone},
	"dost_set_floating_icon": {"set_floating_icon", true, screenNone},
	// Signal-only: turns the marquee off now. screenNone so releasing
	// never lights the indicator it exists to extinguish.
	"dost_release_control": {"release_control", true, screenNone},
	// Tightening approval only; policy refuses loosening. screenNone:
	// no input is delivered, and it must work while a card is pending.
	"dost_downgrade_policy": {"downgrade_policy", true, screenNone},
	// Policy surface (audit A-C3): these three were implemented in
	// policy but never exposed here, so agents could not read the
	// boundary, ask, or start an intent through MCP.
	// Read-only and freeze-exempt in policy: a read-only token may
	// call it, and it answers while an approval card is pending.
	"dost_get_policy": {"get_policy", false, screenNone},
	// Always cards, even under AUTONOMOUS. Mutating so a read-only
	// token cannot pop cards on the user's phone; screenNone because
	// the card is the whole effect and no input is delivered.
	"dost_ask": {"ask", true, screenNone},
	// Distinct phone action from dost_open_url so policy can tell
	// them apart; policy classifies start_intent SENSITIVE, so it
	// cards under BALANCED/STRICT and for high-risk targets even
	// under AUTONOMOUS.
	"start_intent": {"start_intent", true, screenControl},
}

// readOnlyTools is the tool list for a token without the control scope.
func readOnlyTools() []map[string]any {
	var out []map[string]any
	for _, tool := range mcpTools {
		name, _ := tool["name"].(string)
		if spec, ok := toolActions[name]; ok && !spec.mutating {
			out = append(out, tool)
		}
	}
	return out
}

func schema(required []string, props map[string]any) map[string]any {
	s := map[string]any{"type": "object", "properties": props}
	if len(required) > 0 {
		s["required"] = required
	}
	return s
}

func prop(typ, desc string) map[string]any {
	p := map[string]any{"type": typ}
	if desc != "" {
		p["description"] = desc
	}
	return p
}

func enumProp(desc string, values ...string) map[string]any {
	p := prop("string", desc)
	p["enum"] = values
	return p
}

var returnTreeProp = prop("boolean", "Default true: wait for the screen to settle and return the fresh tree. false returns immediately without one.")

var mcpTools = []map[string]any{
	{
		"name":        "dost_get_device_state",
		"description": "Phone state: screen_on, is_locked, ime_visible, screen_size, foreground_package, top windows, service health (accessibility_enabled, notification_listener_enabled, battery_optimization_ignored, post_notifications_granted, plus issues[] with code and user_action only when a permission or setup check needs user attention), sensitive_app_active (the foreground app is protected by Sensitive App Guard and cannot be read or touched), screen_lease (present while a client holds the screen lease, with owner, mine, in_flight and expires_in_ms), and last_actions (the 5 most recent inputs with their outcome). Read last_actions after an `unknown` outcome before retrying.",
		"inputSchema": schema(nil, map[string]any{}),
	},
	{
		"name":        "mobile_snapshot",
		"description": "The current screen as a compact tree, one line per node: [node_id] Class \"text\" desc=\"…\" hint=\"…\" #res_id flags [left,top,right,bottom]. Labels inside a clickable row are folded into that row's line. Password values are never shown. node_ids are valid only until the next tree is returned, and every input tool returns one, so this is rarely needed right after an input.",
		"inputSchema": schema(nil, map[string]any{
			"format":           enumProp("compact (default) or json (one object per node).", "compact", "json"),
			"only_interactive": prop("boolean", "Default true: interactive or labeled nodes only. false also lists bare containers."),
			"max_nodes":        prop("integer", "Default 120 (10-300). Over the cap, text-only nodes are dropped first and truncated=true."),
		}),
	},
	{
		"name":        "mobile_screenshot",
		"description": "Visual fallback: a JPEG of the screen, for when the tree is empty or not enough (canvas, WebView, images). To click a point seen in the image, pass its image pixel to mobile_click with coord_space:\"screenshot\".",
		"inputSchema": schema(nil, map[string]any{
			"max_width": prop("integer", "Max width in pixels (default 540, max 1080)."),
			"quality":   prop("integer", "JPEG quality 30-95 (default 75)."),
		}),
	},
	{
		"name":        "mobile_click",
		"description": "Click one target, delivered exactly once. Select by node_id (preferred), text (text or description; an exact match wins), res_id, or x/y. When several distinct targets match nothing is clicked: the result is not_sent / ambiguous_selector with candidates[].node_id to choose from. Returns the settled screen with window_changed and app_changed, which describe what the click led to and are not errors.",
		"inputSchema": schema(nil, map[string]any{
			"node_id":     prop("integer", "node_id from the latest tree."),
			"text":        prop("string", "Visible text or content description. Can be combined with res_id."),
			"res_id":      prop("string", "Resource id, short (\"send\") or full (\"pkg:id/send\")."),
			"x":           prop("integer", ""),
			"y":           prop("integer", ""),
			"coord_space": enumProp("What x/y are measured in: screen pixels (default) or pixels of the last mobile_screenshot image.", "screen", "screenshot"),
			"long_click":  prop("boolean", ""),
			"return_tree": returnTreeProp,
		}),
	},
	{
		"name":        "mobile_type",
		"description": "Set the text of the focused input field, or of node_id (any Unicode text). Existing text is replaced and reported as value_before; append:true adds to it instead. Reports value and value_matches; password fields are typed into but never read back. submit:true then triggers the field's IME action (search/go/send/done), and text may be omitted to submit only. A multiline chat box has no IME action: you get submit_sent:false with submit_reason:\"no_ime_action\", so click the app's send button. With no field focused the result is not_sent / no_focused_field with candidates.",
		"inputSchema": schema(nil, map[string]any{
			"text":        prop("string", "Text to enter. Optional when submit is true."),
			"node_id":     prop("integer", "Input field from the latest tree. Default: the focused field."),
			"append":      prop("boolean", "Add to the existing text instead of replacing it."),
			"submit":      prop("boolean", "Trigger the field's IME action after typing."),
			"return_tree": returnTreeProp,
		}),
	},
	{
		"name":        "mobile_swipe",
		"description": "Scroll by direction (\"down\" reveals content further down), optionally inside the scrollable node_id. With until_text it keeps scrolling until that text is visible (found:true, match.node_id), the list ends (reached_end) or max_scrolls / the 12s budget runs out (budget_exhausted); text inside input fields does not count. Or swipe between screen coordinates with x1,y1,x2,y2.",
		"inputSchema": schema(nil, map[string]any{
			"direction":   enumProp("Default down.", "down", "up", "left", "right"),
			"node_id":     prop("integer", "Scrollable node from the latest tree. Default: the largest one."),
			"until_text":  prop("string", "Stop as soon as this text (or description) is visible."),
			"exact":       prop("boolean", "With until_text: require an exact match (case-insensitive) instead of a substring match. Default false."),
			"max_scrolls": prop("integer", "With until_text: default 8, max 25."),
			"x1":          prop("integer", "Coordinate swipe start x; use with y1, x2, y2 instead of direction."),
			"y1":          prop("integer", ""),
			"x2":          prop("integer", ""),
			"y2":          prop("integer", ""),
			"duration_ms": prop("integer", "Coordinate swipe duration (default 300, max 3000)."),
			"return_tree": returnTreeProp,
		}),
	},
	{
		"name":        "wait_for_node",
		"description": "Wait up to timeout_ms until every given condition holds, then return the screen: text is visible, text_gone is no longer visible, package is the foreground app. Set exact:true to require exact (case-insensitive) text matching instead of substring matching. matched:false with budget_exhausted:true means it timed out. Use this instead of polling mobile_snapshot. Text inside input fields does not count.",
		"inputSchema": schema(nil, map[string]any{
			"text":        prop("string", "Text or description that must be visible."),
			"text_gone":   prop("string", "Text or description that must have disappeared."),
			"exact":       prop("boolean", "Require an exact match (case-insensitive) for text / text_gone instead of a substring match. Default false."),
			"package":     prop("string", "Package that must be in the foreground."),
			"timeout_ms":  prop("integer", "Default 5000, max 10000."),
			"return_tree": prop("boolean", "Default true. false returns only matched / waited_ms."),
		}),
	},
	{
		"name":        "mobile_press_button",
		"description": "System action: back, home, recents, notifications (open the shade), quick_settings (open the quick-settings panel), dismiss_notifications (close the shade), lock (turn the screen off and lock; Android 9+) or wake. wake reports honestly whether the screen came on and cannot unlock a locked phone.",
		"inputSchema": schema([]string{"action"}, map[string]any{
			"action":      enumProp("", "back", "home", "recents", "notifications", "quick_settings", "dismiss_notifications", "lock", "wake"),
			"return_tree": returnTreeProp,
		}),
	},
	{
		"name":        "mobile_pinch",
		"description": "Two-finger pinch around a centre point (default screen centre): scale > 1 spreads the fingers (zoom in), scale < 1 closes them (zoom out); or give start_distance and end_distance (full finger separation in screen pixels) instead of scale. Reports the effective scale after on-screen clamping. Returns the settled tree like other input tools.",
		"inputSchema": schema(nil, map[string]any{
			"x":              prop("integer", "Centre x in screen pixels (default: screen centre)."),
			"y":              prop("integer", "Centre y in screen pixels (default: screen centre)."),
			"scale":          prop("number", "Zoom factor 0.1-10: >1 zoom in, <1 zoom out."),
			"start_distance": prop("integer", "Initial finger separation in pixels; use with end_distance instead of scale."),
			"end_distance":   prop("integer", "Final finger separation in pixels."),
			"duration_ms":    prop("integer", "Gesture duration (default 400, max 3000)."),
			"return_tree":    returnTreeProp,
		}),
	},
	{
		"name":        "dost_clipboard",
		"description": "Read or write the system clipboard. Sensitive (clipboards hold passwords and codes): it approval-cards under BALANCED and STRICT, and a read-only token cannot call it. action read returns text; an empty clipboard or an Android 10+ background-read refusal returns not_sent / clipboard_unavailable_or_empty (the two cannot be told apart) instead of a fake empty string. action write sets text and reports verified when a read-back confirms it. The approval card never shows clipboard content.",
		"inputSchema": schema([]string{"action"}, map[string]any{
			"action": enumProp("", "read", "write"),
			"text":   prop("string", "Text to put on the clipboard (write only)."),
		}),
	},
	{
		"name":        "mobile_list_apps",
		"description": "List installed launchable apps (name and package), optionally filtered by query.",
		"inputSchema": schema(nil, map[string]any{
			"query": prop("string", ""),
		}),
	},
	{
		"name":        "mobile_open_app",
		"description": "Launch an app by package or display name (e.g. \"com.android.chrome\" or \"Chrome\") and wait for it: launched tells whether it reached the foreground. Wakes the screen first; a locked phone gives not_sent / device_locked, several matching apps give ambiguous_app with candidates, and an app covered by Sensitive App Guard gives blocked_app.",
		"inputSchema": schema([]string{"app"}, map[string]any{
			"app":         prop("string", ""),
			"return_tree": returnTreeProp,
		}),
	},
	{
		"name":        "dost_open_url",
		"description": "Open an http(s) URL with the phone's default handler and return the resulting screen. App schemes (e.g. geo: or spotify:) need allow_deep_link:true; intent:, file: and content: URLs are always refused.",
		"inputSchema": schema([]string{"url"}, map[string]any{
			"url":             prop("string", ""),
			"allow_deep_link": prop("boolean", "Allow a non-http(s) app scheme."),
			"return_tree":     returnTreeProp,
		}),
	},
	{
		"name":        "dost_get_notifications",
		"description": "Recent notifications, captured in real time even with the screen off (chat messages included). Replyable ones carry a reply_key bound to that conversation. Notifications from apps covered by Sensitive App Guard are left out.",
		"inputSchema": schema(nil, map[string]any{
			"package_filter": prop("string", ""),
			"limit":          prop("integer", "Default 30, max 100."),
			"only_replyable": prop("boolean", ""),
		}),
	},
	{
		"name":        "dost_reply_notification",
		"description": "Reply through a notification's inline reply (RemoteInput) without opening the app or the screen. If the reply_key no longer names the same conversation the result is not_sent / notification_changed or notification_gone: read dost_get_notifications again. The same message to the same conversation within 60s is refused (duplicate_suspected) unless allow_duplicate. Pass a unique operation_id so a retry returns the first result instead of sending twice; an id is yours alone and stands for one message, so reusing it for another message gives not_sent / operation_id_conflict. app_acknowledged tells whether the app updated its notification within 2s of delivery.",
		"inputSchema": schema([]string{"reply_key", "message"}, map[string]any{
			"reply_key":       prop("string", "From dost_get_notifications."),
			"message":         prop("string", ""),
			"operation_id":    prop("string", "Idempotency key chosen by the caller."),
			"allow_duplicate": prop("boolean", "Send even if this exact message just went to the same conversation."),
		}),
	},

	{
		"name":        "dost_shell",
		"description": "Run a shell command on the phone through the optional Shizuku backend (shell uid, no root). Only works when the user enabled Shizuku in Dost Settings and granted permission; otherwise not_sent with shizuku_disabled / shizuku_unavailable / shizuku_permission_denied. Returns exit_code, stdout, stderr (each capped, truncated:true when cut) and timed_out. Pause and Sensitive App Guard still apply. Prefer the dedicated tools when they can do the job; this is for what they cannot reach. Always pass purpose: the plain-language final goal, shown as the approval-card headline so the user can judge without reading shell.",
		"inputSchema": schema([]string{"command"}, map[string]any{
			"command":    prop("string", "Shell command, run with sh -c."),
			"purpose":    prop("string", "Final purpose in plain language, in the user's language, e.g. \"卸载某个应用\". Shown on the approval card; the raw statement may be hidden at the user's simple detail level."),
			"timeout_ms": prop("integer", "Default 30000, max 120000."),
		}),
	},
	{
		"name":        "dost_ui_dump",
		"description": "Full UI hierarchy XML from uiautomator through the optional Shizuku backend, for apps whose accessibility tree is empty (mobile_snapshot returns no nodes). Same Shizuku requirements and refusals as dost_shell. Note: uiautomator briefly suspends accessibility services, so wait a few seconds before the next accessibility tool. Returns xml (capped, truncated:true when cut).",
		"inputSchema": schema(nil, map[string]any{}),
	},
	{
		"name":        "dost_input_text",
		"description": "Type text into the currently focused field through the optional Shizuku backend, for when mobile_type fails with no_focused_field. Clipboard paste first (any Unicode), ASCII input-text fallback; method says which ran. Same Shizuku requirements and refusals as dost_shell. Tap the field first so it is focused.",
		"inputSchema": schema([]string{"text"}, map[string]any{
			"text": prop("string", "Text to enter."),
		}),
	},
	{
		"name":        "vdisplay_create",
		"description": "Start the hidden virtual display: a separate screen, apart from the phone's main screen, that apps can run on without disturbing the user. Requires the optional Shizuku backend enabled in Dost Settings. Defaults to the main display's physical size and density (size_source says physical, logical or explicit). Idempotent at the same size; a different size while running is refused until vdisplay_stop. Returns display_id, flag_tier, display_group_id and has_own_focus; tier 1 or group 0 means the display follows the main screen's power state. A probe that died with a display up is restarted once and reported as restarted_after_death with previous_death_note.",
		"inputSchema": schema(nil, map[string]any{
			"width":  prop("integer", "Virtual display width in pixels (default: main display physical width)."),
			"height": prop("integer", "Virtual display height in pixels (default: main display physical height)."),
			"dpi":    prop("integer", "Virtual display density (default: main display physical density)."),
		}),
	},
	{
		"name":        "vdisplay_status",
		"description": "State of the hidden virtual display (separate from the main screen): running, display_id, size, size_source, flag_tier, display_group_id, has_own_focus, frame_count, last frame age, uptime_ms, last_action, idle_ms and idle_timeout_ms (the session auto-stops after about 30 idle minutes), last_death_note / restarted_after_death / last_stop_reason when they happened, plus probe diagnostics. Never starts anything. The display auto-adapts orientation to the foreground app (in-place resize, same display id; orientation and last_orientation_switch say where it stands), so width/height may swap between calls — re-read them instead of caching.",
		"inputSchema": schema(nil, map[string]any{}),
	},
	{
		"name":        "vdisplay_open_app",
		"description": "Launch an app by package or display name onto the hidden virtual display instead of the main screen, which stays untouched. Common Chinese names resolve app-side (微信, B站, 抖音, Clash, 计算器, 设置 and more; resolved_alias says when one matched). Requires vdisplay_create first and the Shizuku backend. Reports launched_on_display; if the task drifted to another display, drifted_to and the repin attempt are reported. Apps covered by Sensitive App Guard are refused. screenshot_after:true also returns the resulting virtual screen as an image in the same response.",
		"inputSchema": schema([]string{"app"}, map[string]any{
			"app":              prop("string", ""),
			"screenshot_after": prop("boolean", "Also return a virtual-display screenshot image after launching."),
			"max_width":        prop("integer", "With screenshot_after: max image width (default 540)."),
			"quality":          prop("integer", "With screenshot_after: JPEG quality 30-95 (default 75)."),
		}),
	},
	{
		"name":        "vdisplay_screenshot",
		"description": "JPEG of the hidden virtual display (separate from the main screen), with display_id, flag_tier, frame_age_ms, is_black, frame_hash and changed_since_last_screenshot in the meta, so an unchanged screen need not be re-read. Click points from this image with vdisplay_click coord_space:\"screenshot\".",
		"inputSchema": schema(nil, map[string]any{
			"max_width": prop("integer", "Max width in pixels (default 540, max 1440)."),
			"quality":   prop("integer", "JPEG quality 30-95 (default 75)."),
		}),
	},
	{
		"name":        "vdisplay_click",
		"description": "Tap on the hidden virtual display, selected by node_id or text/res_id from vdisplay_tree (preferred when the tree is non-empty), or by x/y in virtual-display pixels (or last vdisplay_screenshot image pixels with coord_space:\"screenshot\"). Several distinct text matches are refused as ambiguous_selector with candidates. The main screen is not touched. Returns visible_packages and foreground_changed. screenshot_after:true also returns the resulting virtual screen as an image in the same response. Requires vdisplay_create first and the Shizuku backend.",
		"inputSchema": schema(nil, map[string]any{
			"node_id":          prop("integer", "node_id from the latest vdisplay_tree."),
			"text":             prop("string", "Visible text or content description on the virtual display. Can be combined with res_id."),
			"res_id":           prop("string", "Resource id, short (\"send\") or full (\"pkg:id/send\")."),
			"x":                prop("integer", ""),
			"y":                prop("integer", ""),
			"coord_space":      enumProp("What x/y are measured in: virtual-display pixels (default) or pixels of the last vdisplay_screenshot image.", "screen", "screenshot"),
			"screenshot_after": prop("boolean", "Also return a virtual-display screenshot image after the tap."),
			"max_width":        prop("integer", "With screenshot_after: max image width (default 540)."),
			"quality":          prop("integer", "With screenshot_after: JPEG quality 30-95 (default 75)."),
		}),
	},
	{
		"name":        "vdisplay_swipe",
		"description": "Swipe between points on the hidden virtual display, in virtual-display pixels or last-screenshot pixels with coord_space:\"screenshot\". The main screen is not touched. Returns visible_packages and foreground_changed. Requires vdisplay_create first and the Shizuku backend.",
		"inputSchema": schema([]string{"x1", "y1", "x2", "y2"}, map[string]any{
			"x1":          prop("integer", ""),
			"y1":          prop("integer", ""),
			"x2":          prop("integer", ""),
			"y2":          prop("integer", ""),
			"duration_ms": prop("integer", "Swipe duration (default 300, max 3000)."),
			"coord_space": enumProp("What the points are measured in: virtual-display pixels (default) or pixels of the last vdisplay_screenshot image.", "screen", "screenshot"),
		}),
	},
	{
		"name":        "vdisplay_key",
		"description": "Send a key to the hidden virtual display: an Android keycode number or back/home/enter/delete/tab/space. Refused with no_own_focus when the display cannot take key focus, because the key would land on the main screen instead.",
		"inputSchema": schema([]string{"keycode"}, map[string]any{
			"keycode": map[string]any{"description": "Android keycode number, or back/home/enter/delete/tab/space."},
		}),
	},
	{
		"name":        "vdisplay_stop",
		"description": "Stop the hidden virtual display and its probe process. Apps on it are destroyed with the display. Reports was_visible_packages, the apps that were on it. Works even if the Shizuku backend was switched off after starting.",
		"inputSchema": schema(nil, map[string]any{}),
	},
	{
		"name":        "vdisplay_tree",
		"description": "Accessibility tree of the hidden virtual display, same compact format as mobile_snapshot, with node_ids scoped to this display's latest tree (click them with vdisplay_click node_id). Cheaper and more precise than a screenshot; apps that expose no tree return node_count 0, so fall back to vdisplay_screenshot. The main screen's tree never includes virtual-display windows, and vice versa. Requires vdisplay_create first and the Shizuku backend.",
		"inputSchema": schema(nil, map[string]any{
			"format":           enumProp("compact (default) or json (one object per node).", "compact", "json"),
			"only_interactive": prop("boolean", "Default true: interactive or labeled nodes only. false also lists bare containers."),
			"max_nodes":        prop("integer", "Default 120 (10-300)."),
		}),
	},
	{
		"name":        "vdisplay_type",
		"description": "Type text (any Unicode, including Chinese) into the focused field on the hidden virtual display via clipboard paste. The user's previous clipboard is saved and restored around the paste. Refused with no_own_focus when the display cannot take key focus, because the paste would land on the main screen. Tap the field first so it is focused. Requires vdisplay_create first and the Shizuku backend.",
		"inputSchema": schema([]string{"text"}, map[string]any{
			"text": prop("string", "Text to enter."),
		}),
	},
	{
		"name":        "vdisplay_wait",
		"description": "Wait server-side until the hidden virtual display's frame changes (frame-hash polling in the probe, no screenshot transfer), then report changed, elapsed_ms and the new frame_hash / frame_age_ms / is_black. Use instead of polling vdisplay_screenshot while an app loads. baseline_hash defaults to the current frame; pass a frame_hash from an earlier screenshot to wait for any change since then.",
		"inputSchema": schema(nil, map[string]any{
			"timeout_ms":    prop("integer", "Default 5000, max 30000."),
			"baseline_hash": prop("string", "Frame hash to compare against (default: current frame)."),
		}),
	},
	{
		"name":        "dost_set_floating_icon",
		"description": "Set the floating-ball icon shown on the phone while you drive it, from your own avatar art. image_base64 is a PNG/JPEG/WebP (animated WebP ok) or GIF image, up to 2 MiB, applied immediately and kept in app-private storage. state picks which ball state it covers: default (fallback slot) or any canonical ball state — Lifecycle (sleeping, waking, idle, listening, thinking, searching, working), Reactions (excited, surprised, suspicious, angry, drowsy, happy, curious, confused, bored, proud, shy, sad, laughing, scared, playful, celebrate), Agent morphs (orbit, radar, progress), Product lifecycle (spawning, humming, loading, dictating, writing, sending, receiving, uploading, notifying, alerting, dragging, bouncing, powering-down); upload several states to animate the ball through your session. The user can override or clear it in Dost Settings.",
		"inputSchema": schema([]string{"image_base64"}, map[string]any{
			"image_base64": prop("string", "Base64-encoded image bytes (PNG/JPEG/WebP/GIF, max 2 MiB)."),
			"state":        enumProp("Which ball state this art covers (default: default).", "default", "sleeping", "waking", "idle", "listening", "thinking", "searching", "working", "excited", "surprised", "suspicious", "angry", "drowsy", "happy", "curious", "confused", "bored", "proud", "shy", "sad", "laughing", "scared", "playful", "celebrate", "orbit", "radar", "progress", "spawning", "humming", "loading", "dictating", "writing", "sending", "receiving", "uploading", "notifying", "alerting", "dragging", "bouncing", "powering-down"),
		}),
	},
	{
		"name":        "dost_release_control",
		"description": "Signal that you are done driving for now: turns the on-screen marquee (the '<agent> 正在操控' border) off immediately instead of waiting for its lease to expire. Call it whenever you know you will not call another tool next — task finished, waiting on the user, handing back. Idempotent, takes no screen lease, and does not stop the virtual display (vdisplay_stop does that). The next input tool lights the marquee again. Results carry _meta.active_signals.marquee_active so you can confirm it went off.",
		"inputSchema": schema(nil, map[string]any{
			"reason": prop("string", "Optional short reason, recorded in the audit log (e.g. \"task done\")."),
		}),
	},
	{
		"name":        "dost_downgrade_policy",
		"description": "Tighten the approval policy yourself: AUTONOMOUS -> BALANCED -> STRICT (skipping a step is allowed; no policy argument means one step stricter). Use it when handing control back or when the user asks for more confirmation, e.g. over voice. This only ever tightens: asking for a looser policy than the current one is refused with ERR_POLICY_UPGRADE_BLOCKED — only the user can loosen it, in Dost Settings. Idempotent at the target. Returns policy, previous_policy and changed.",
		"inputSchema": schema(nil, map[string]any{
			"policy": enumProp("Target policy, must be stricter than or equal to the current one. Omit for one step stricter.", "STRICT", "BALANCED", "AUTONOMOUS"),
			"reason": prop("string", "Optional short reason, recorded in the audit log."),
		}),
	},
	{
		"name":        "dost_get_policy",
		"description": "Read the current approval boundary before driving: policy (STRICT, BALANCED or AUTONOMOUS), available_tiers, shell_enabled, the approval-card timing rules, and guard_state. Read-only, takes no screen lease, and answers even while an approval card is pending, so you can check why a call carded instead of guessing. Refused only while the emergency stop is locked.",
		"inputSchema": schema(nil, map[string]any{}),
	},
	{
		"name":        "dost_ask",
		"description": "Ask the user a yes/no question on an approval card and wait for the answer. This always cards, even under AUTONOMOUS — use it before an irreversible or ambiguous step instead of guessing. Approved returns answer:\"approved\"; rejected or timed out returns an error and nothing else runs. The wait is timeout_sec, clamped to 60-300 seconds (default 60); an untouched card denies by default at the deadline. Write title/question/consequence in the user's language, stating the final purpose plainly.",
		"inputSchema": schema([]string{"question"}, map[string]any{
			"title":        prop("string", "Card headline: the final purpose in plain language. Defaults to the tool name, so pass one."),
			"detail":       prop("string", "Card body with the specifics the user needs to judge. Defaults to question."),
			"question":     prop("string", "The yes/no question being asked."),
			"consequence":  prop("string", "What happens if the user approves (and what does not happen if they refuse)."),
			"source_label": prop("string", "Where this comes from, shown on the card (e.g. the app or task name)."),
			"timeout_sec":  prop("integer", "How long to wait for an answer, clamped to 60-300. Default 60."),
		}),
	},
	{
		"name":        "start_intent",
		"description": "Open a URL or app deep link as an intent, through the sensitive path: it cards for approval under BALANCED and STRICT, and high-risk targets (accessibility, install, VPN, device-admin and similar system pages) card even under AUTONOMOUS. intent:, file: and content: URLs are always refused, and targeting Dost itself is blocked. App schemes (e.g. geo: or spotify:) need allow_deep_link:true. Returns the resulting screen, like dost_open_url.",
		"inputSchema": schema([]string{"url"}, map[string]any{
			"url":             prop("string", "URL or deep link to open, with scheme (e.g. https://… or geo:…)."),
			"allow_deep_link": prop("boolean", "Allow a non-http(s) app scheme."),
			"return_tree":     returnTreeProp,
		}),
	},
}
