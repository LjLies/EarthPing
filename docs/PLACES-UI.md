# Places UI and device checks

Use a debug APK for phone checks. Upgrade in place to exercise migration. Test with
the software keyboard, large text, light and dark themes, landscape and a TV remote.

## Keep these behaviours

- My location stays first, recognisable by its icon and its place above the heading. It shares the editor
  with watches and remains a point. Only watched places can move or be removed.
- Editing preserves priority, ID and alert preferences. A search result or map pick
  previews a draft. Save commits it. Back offers to save or discard changes. Keep
  Save visible and protect the draft from late search results.
- Phone testing confirmed keyboard dismissal and map visibility after Enter. Check
  the search icon too. An unsuccessful search brings back the place, name included, as
  it was before the search.
- The grip drags a watch at once, the rest of the row after a long press. Screen readers
  and switches get Move up and Move down as actions of the row instead of a visible
  menu. Retain the TV arrows and focus the moved entry. Check the animation by swapping rows three and
  four. The feed-only label can stay in the same position while the names swap.
- Removal is in the bar below the editor, for an existing watch only, and asks for
  confirmation by the saved name, even after a draft rename. A bin on every row made the
  list heavy. Reconsider swipe only if accidental removal and gesture conflicts can be
  prevented.

## Follow-up from phone testing

1. With no point, Enter searches. With a point, Enter finishes renaming and
   the magnifier searches again. Check the keyboard closes and the attribution
   fits with the map. Tap the coordinates to edit them and cancel to keep the draft.
   Check the full coordinate precision survives a rename.
2. A dragged row stays under the finger where it was touched. Test both the grip and
   a long press on the name. It moves only up and down, the other rows make room, and
   the list scrolls when the finger nears its top or bottom. A tap still opens the
   editor and a swipe on the row still scrolls.

## Watched areas

Check that the map circle follows the selected centre, including near the date line.
Try a point, a broad radius and both notification rules. Reorder and reopen the entry
to check persistence. Verify that a personal countdown still uses the user's exact
point. Compare push and live results with the same event, including an epicentre
outside the circle that produces shaking inside it.

Change the magnitude repeatedly at zero radius. Radius should pulse on each
change and again after moving the slider away from zero and back. Switch both
thresholds off and check the selectors pulse. The reason for disabled Save stays
in the bar below the form until corrected, even with the form scrolled away. The bar
is always there, with room for the longest message, so nothing moves when it changes:
drag Radius to zero and back with a magnitude set, and the slider must stay put.
Check narrow screens, large fonts, disabled animations and the screen reader label
of the X. The X and Save at the top are the same for every place, and the X asks
before discarding changes, like Back. A TV has Cancel and Save below the form instead,
and no X or back arrow at the top of any screen: Android's TV guidelines leave going back to the remote,
but ask for a Cancel button where the only other actions confirm or delete.
The map takes the height the other controls leave, so that the whole form fits a phone
screen without scrolling. In manual mode, My location has a separate labelled Use detected action.
Check that cancelling a rename leaves the manual point and mode unchanged.

## Sources and consent checks

Use a debug install. Check the existing server address and push setting survive
an upgrade. In Settings → Sources, check that only an editable provider offers
server input. A blank field must not connect even if a suggestion is visible.
Cancel both the mode and disclosure dialogs and check the old feed stays active.

With alerts on and no feed configured, choose a worldwide magnitude or save a
watch with a radius. Expect one quiet recommendation without place details.
Dismiss it and check the review remains in Settings and Places. Decline with
"Don't use" and confirm that reordering places does not prompt again.
Repeat with notification permission off and check the in-app review.

Approve SeismicPortal in Automatic. Clear the worldwide threshold and remove
the last watch needing a feed. The feed should enter standby. Reintroduce the
need and check that it resumes without another prompt. Try Always enabled.
A report must not start a personal countdown.

Enable a test ShakePing endpoint alongside SeismicPortal. Check concurrent delivery,
the separate push disclosure and the fallback to a live connection. Check with
the screen off and after a network change. Turn Google off briefly and verify
feed status and receipt, then restore it. Check re-enabling Google reconnects
without changing the watched list or spending a second slot on the same cell.

### Monitoring details

Tap the waves in a place's row. Check the saved snapshot against
the live connections. With only a cell provider and a catalogue, the fourth
distinct watch outside home should show a missing cell slot and reports only.
Prioritise it for early warning and save. After reconnection the crossed-out signal
waves should lose their line there. Its cell covers the centre, while the catalogue checks the
circle. Check that My location keeps its slot. Turn off alerts and verify that
the waves are crossed out. With push enabled, disabling the catalogue must leave the
warning server and registration intact.

### Places list

A row says the place's radius and rules, then in words whether early warning works.
Coordinates are in the editor. "Add a place" floats over the list; check that the last
row scrolls clear of it. A TV has the button above the list instead.

### Source setup

Changing Automatic to Always enabled or back keeps approval for the same recipient.
Check that editing the address still requires disclosure. Show a short host and port
only when parsing it reproduces the exact endpoint, including transport security.

Future work includes scanning a QR code into the address field. Treat it as untrusted
draft text. Validate it through the provider, show the recipient and require normal
consent before making a connection.

The waves by My location and by a watched place open the same kind of saved snapshot.
The editor has no button for it: the snapshot doesn't cover unsaved changes. Check that the summary explains how to recover from exhausted slots,
a disconnected warning source and disabled alerts. The Sources list has a
heading for early warning sources and one for reports only. A crossed-out cloud on the
right means that connecting failed. Enable a source and check that it says "Connecting…"
without the cloud, then "Live feed connected", and that nothing moves in between.
A disabled source or a source on standby should have no crossed-out cloud.

Recommended sources are at the top of the list, each with a Connect button and what it gives for
which place. The location takes precedence over a watched place. They return to their own heading
once accepted or refused. A source that was never accepted says "Not enabled", not "Automatic",
and tapping it shows its consent text directly. The mode can be changed afterwards.
The notification and the review button in Places also show the consent texts one after the other
("Wolfx (1 of 2)"): Connect, Not now or Don't use. Back ends the review and changes nothing.
