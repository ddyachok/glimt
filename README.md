<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset=".github/logo-dark.png">
  <img src=".github/logo.png" width="160" height="160" alt="Glimt icon: lines of light rising from one point">
</picture>

# Glimt

An AI tutor for tech interview prep, on iPhone and Mac.<br>
Paste a job post, get a route of topics. A topic lights up only after you prove you know it.

**iOS · macOS** · **Kotlin Multiplatform** · **Compose Multiplatform** · **Claude API**

</div>

![Glimt on Mac and iPhone: the interview topic route and the plan](media/preview.png)

My own product, built on my own time. The full source is private; this repo shows what it does, how it is built, and a few files from it in [`samples/`](samples). I'm happy to walk through the rest on a call.

## Trailer

[![Glimt trailer, 22 s](media/trailer-poster.jpg)](media/trailer.mp4)

22 seconds: [media/trailer.mp4](media/trailer.mp4).

## Why

AI study tools explain a topic and quiz you, but they never check that you understood it. Before an interview with a date on it, that is the wrong kind of practice.

## How it works

- **The job post sets the route.** Topics and their priority come from the vacancy.
- **It checks before it teaches.** The tutor probes what you already know, then plans and teaches only the gaps.
- **Proof, not reading.** A topic passes when you explain it in your own words or find the buggy line in real code.
- **It comes back.** A passed topic returns for a re-check on a 3, 7, 21, 60 day ladder. Each pass climbs a rung; typed answers stop at 21 days and only a spoken answer reaches 60. An interview date pulls the next check closer without losing the rung.
- **The knowledge tree.** Proven topics grow a tree you can walk, with links between related topics.

![The route on Mac: five topic lines converge on the interview date](media/route.jpg)

![iPhone: the plan, a "tap the line that causes it" check, and a topic in the tree](media/iphone.jpg)

![The knowledge tree: a topic in the centre, related topics around it](media/tree.jpg)

## How it is built

| Layer | What |
|---|---|
| Client | One Kotlin Multiplatform codebase: Compose Multiplatform UI for iPhone and Mac, shared domain and data layers |
| iPhone shell | Every tab is a real `UINavigationController` with one Compose screen per stack entry, so back swipes, large titles and search bars are native. Kotlin owns the stack; Swift applies it |
| Backend | Node.js + TypeScript API with Postgres. The Claude API is called only from the backend, so keys and prompts never ship in the app |
| Spaced re-checks | A pure function over a 3, 7, 21, 60 day ladder, covered by unit tests |

## Two problems worth telling

- **Large titles over Compose on iOS 26.** A native large title needs a `UIScrollView` to follow. Compose has none, so a transparent proxy scroll view mirrors the Compose scroll offset. On iOS 26 UIKit draws the large title inside that scroll view, so the proxy has to sit over Compose, not behind it, or the title never appears.
- **The same app on two platforms.** Mac uses a sidebar and wide layouts, iPhone uses tabs and sheets, and both run the same screens and logic from Kotlin.

## Code samples

Copied unchanged from the private repos, so they show real code but do not build on their own.

| File | What it shows |
|---|---|
| [`ios-shell/TabStackController.swift`](samples/ios-shell/TabStackController.swift) | One iPhone tab as a `UINavigationController` of Compose screens. Kotlin sends the stack, Swift diffs it, and a native back swipe is reported back to Kotlin |
| [`kotlin-navigation/TabStacks.kt`](samples/kotlin-navigation/TabStacks.kt) | Per-tab back stacks as an immutable value: every push, pop and tab switch returns a new state plus the entries whose saved UI state can be dropped. No Compose, so it is unit-tested on its own |
| [`shared-viewmodel/NextViewModel.kt`](samples/shared-viewmodel/NextViewModel.kt) | A shared ViewModel used by iPhone and Mac: one UI state, optimistic «Later» that hides a card while the server write is in flight, and an empty state that is never a blank card |
| [`shared-viewmodel/NextViewModelTest.kt`](samples/shared-viewmodel/NextViewModelTest.kt) | Its tests in `commonTest`, run on every platform |
| [`compose-screen/PathScreen.kt`](samples/compose-screen/PathScreen.kt) | The interview plan screen in Compose Multiplatform. The screen never routes: taps go out through `PathActions`, and each host decides where they lead |
| [`backend/solid.ts`](samples/backend/solid.ts), [`solid.test.ts`](samples/backend/solid.test.ts) | The re-check scheduler on the backend: the day ladder, voice vs typed evidence, and an interview cap that moves the due date but keeps the rung |
