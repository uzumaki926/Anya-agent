# Anya character with Rive — plan (not built yet)

Rive gives smooth state-machine animation: expressions, lip-sync and hair flip in one
small `.riv` file. The app side is ready for it (`AnyaAvatar(status)` is the one entry
point), but the `.riv` file itself has to be made in the Rive editor — it cannot be
generated from code here.

## What the app already has

- `ui/AnyaAvatar.kt` — one composable that draws Anya for a given `AnyaStatus`
  (IDLE, LISTENING, THINKING, ACTING, SPEAKING, ERROR). Today it is a Compose Canvas face.
- `AnyaStatus` is set by the agent loop, so the state is already the animation input.
- No character image is bundled (removed on request).

## What a Rive version needs

1. **The `.riv` file** (one file, made in the Rive editor):
   - artboard `anya`, 1:1, transparent background;
   - a state machine `main` with inputs:
     - `emotion` (number) — 0 idle, 1 listening, 2 thinking, 3 acting, 4 speaking, 5 error;
     - `talking` (boolean) — mouth open/close loop while speaking;
     - `blink` (trigger) — one blink;
     - `hair` (trigger) — the hair flip.
   - 6 emotion states + blend transitions (about 200 ms) between them.
2. **Runtime dependency**: `app.rive:rive-android` (Compose: `RiveAnimation`), plus the
   `.riv` in `res/raw/anya.riv`.
3. **Glue** (about 40 lines, in `AnyaAvatar`): map `AnyaStatus` → `emotion` number,
   `SPEAKING` → `talking = true`, and fire `blink` every few seconds. Everything else in
   the app stays as it is.
4. **Fallback**: if the `.riv` is missing or fails to load, keep the current Canvas face.

## Why it is not done yet

- `rive.app` / `releases.rive.app` are not reachable from this sandbox, so the Rive CLI
  (which builds `.riv` from text) cannot be installed here.
- If you install the CLI on your own machine (`curl -fsSL https://releases.rive.app/cli/install.sh | sh`),
  the `.riv` can be built there and dropped into `res/raw/`.

## Order of work when the `.riv` arrives

1. add the dependency + `res/raw/anya.riv`;
2. rewrite `AnyaAvatar` to `RiveAnimation` with the state machine inputs;
3. keep the Canvas face as fallback;
4. check the 6 statuses + blink + hair flip on a device.
