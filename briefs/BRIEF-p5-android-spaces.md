# BRIEF — Neighborhood P5, Android slice: clan spaces in the app

Implements cross-family-build-plan.md P5 for Android (backlog cf-p5-neighborhood-spaces).
Server + bench slice 1 merged Dec 10; cross-box replication of the hood dataset
PROVEN Dec 12 (29/30, lab fixture). P4 Android multi-family merged Dec 12
(FamilyRecord kind incl. clan; switcher; household names).

## Governing rule (William, Dec 3): "social life crosses, household operations stay home."
The neighborhood is a larger version of a house — same house features, clan-wide
audience, different dataset. Reuse the existing screens re-aimed at the clan
dataset (one experience, three clients); do not build parallel feature code.

## Scope
1. The app reaches clan spaces through the clan family record (P4 plumbing).
2. What crosses, in this build: bulletin chat, messages, photo wall + photo
   posts, events + RSVP, announcements. (Watch/TV state and games follow the
   same scoping — include them only if the existing screens re-aim cleanly;
   otherwise note them as remaining in the report.)
3. What must NOT appear in the clan view, by the rule: chores, shopping/meal
   lists, bedrooms, parent controls/monitoring, utility room.
4. Authorization is against the CLAN roster, not a home roster; announcements
   stay clan-admins-only; kids participate under home rules (no monitoring
   concepts inside the clan view).
5. A kids home visibility level carries into the Neighborhood only under the
   settled Dec 9 rule (only when surveillance is enabled for that kid).

## ROUTES (route gate — verify each against the ~/TinywebRust box parser)
Same routes and record types as the house features, aimed at the clan dataset
base: bulletin/group chat (group message fields per audit), photo post type
184, event type 162, RSVP type 180 {event,status}, announcement type 179
{text}, game types 174/175 if games are included. Copy the exact audit rows
you use into the report.

## Reference
iPhone is the reference for screens where an iOS equivalent exists; where the
iOS P5 slice has not landed yet, follow the bench (webui) neighborhood screens,
which are live-proven.

## Proof expected in the report
Wire + app tests: clan record opens the spaces; crossed features read/write
against the clan dataset; excluded features absent from the clan view;
announcement write refused for non-clan-admin. Full suites green, APK builds.
State plainly what is NOT live-proven on a real box/phone.
