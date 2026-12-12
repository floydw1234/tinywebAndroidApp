# Brief: Call while in lobby — auto-leave (Android slice)
Backlog: call-lobby-decision. DECIDED by William Dec 10, 2026: when a call starts while you are in the voice lobby, you LEAVE the lobby automatically. No prompt.
CONTEXT: the lobby is types 177 (presence) / 178 (mesh signals), room "game-room", in the game room. Calls use type 168 signals. Android lobby protocol landed Dec 10 (main 2d77586 era).
IMPLEMENT (Android, this worktree): starting an outgoing call OR accepting an incoming call while lobby-joined must first leave the lobby cleanly (send the 177 leave, tear down lobby mesh peers), then proceed with the call exactly as today. If lobby leave fails, still proceed with the call and log it — never block a call on the lobby.
ROUTES: 177 lobby presence (leave), 178 lobby signal teardown, 168 call signal — copy exact shapes from ~/TinyWebC api.rs / protocol code, do not invent fields.
DELIVER: tests green (fresh gradle run), APK builds, REPORT.md (contract rows checked + what is NOT live-proven), commits on branch wt-calllobby. NO merge, NO install. iOS + bench slices are separate jobs.
