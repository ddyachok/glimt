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

My own product, built on my own time. The source is private; this repo shows what it does and how it is built. I'm happy to walk through the code on a call.

## Trailer

[![Glimt trailer, 22 s](media/trailer-poster.jpg)](media/trailer.mp4)

22 seconds: [media/trailer.mp4](media/trailer.mp4).

## Why

AI study tools explain a topic and quiz you, but they never check that you understood it. Before an interview with a date on it, that is the wrong kind of practice.

## How it works

- **The job post sets the route.** Topics and their priority come from the vacancy.
- **It checks before it teaches.** The tutor probes what you already know, then plans and teaches only the gaps.
- **Proof, not reading.** A topic passes when you explain it in your own words or find the buggy line in real code.
- **It comes back.** A passed topic returns for a re-check after 3, 7, 21 and 60 days.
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
| Spaced re-checks | A fixed ladder of 3, 7, 21 and 60 days, covered by unit tests |

## Two problems worth telling

- **Large titles over Compose on iOS 26.** A native large title needs a `UIScrollView` to follow. Compose has none, so a transparent proxy scroll view mirrors the Compose scroll offset. On iOS 26 UIKit draws the large title inside that scroll view, so the proxy has to sit over Compose, not behind it, or the title never appears.
- **The same app on two platforms.** Mac uses a sidebar and wide layouts, iPhone uses tabs and sheets, and both run the same screens and logic from Kotlin.
