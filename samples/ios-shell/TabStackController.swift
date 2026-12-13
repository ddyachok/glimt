import SwiftUI
import UIKit
import DistillKit

/// One tab's stack as a real `UINavigationController`: one `ScreenController`
/// per Kotlin stack entry, pushed and popped with the system animation, the
/// edge and full-width back swipes and the Liquid Glass back button.
///
/// Kotlin owns the stack (`setStack`); a native back is reported to it
/// (`IosSession.nativePopped`) and the stack it sends next matches what is
/// already on screen.
final class TabStackController: UINavigationController, UINavigationControllerDelegate, UIGestureRecognizerDelegate {

    // MARK: - Properties

    private let tabIndex: Int
    private let session: IosSession

    /// The screens of the stack Kotlin sent last, by entry.
    private var screens: [Int64: ScreenController] = [:]
    /// The entries of the stack Kotlin sent last, root first.
    private var entryIDs: [Int64] = []
    /// A stack that arrived during a transition, applied once it ends.
    private var pending: [IosScreen]?

    // MARK: - Methods

    /// Shows Kotlin's stack for the tab: a new top is pushed, a dropped one popped.
    func setStack(_ list: [IosScreen]) {
        pending = list
        applyPending()
    }

    /// The screen of entry `entryId`, if this tab's stack holds it.
    func screen(entryId: Int64) -> ScreenController? {
        screens[entryId]
    }

    // MARK: - UINavigationControllerDelegate

    func navigationController(_ navigationController: UINavigationController, willShow viewController: UIViewController, animated: Bool) {
        guard let screen = viewController as? ScreenController else {
            return
        }

        let revealsBar = isNavigationBarHidden && !screen.hidesNavigationBar
        if revealsBar, animated, let coordinator = transitionCoordinator {
            // Back from a screen with its own bar (the tutor's): UIKit would
            // draw the incoming bar at full strength over both screens from the
            // first frame, hiding the outgoing bar as it slides away. Fade it
            // in with the transition instead, which a back swipe drives.
            setNavigationBarHidden(false, animated: false)
            navigationBar.alpha = 0
            coordinator.animate(alongsideTransition: { [weak self] _ in
                self?.navigationBar.alpha = 1
            }, completion: { [weak self] _ in
                self?.navigationBar.alpha = 1
            })
        }
        else {
            setNavigationBarHidden(screen.hidesNavigationBar, animated: animated)
        }
        // A back swipe let go early: the screen stays, and so does its bar.
        transitionCoordinator?.notifyWhenInteractionChanges { [weak self] context in
            guard context.isCancelled, let from = context.viewController(forKey: .from) as? ScreenController else {
                return
            }

            self?.setNavigationBarHidden(from.hidesNavigationBar, animated: true)
        }
    }

    func navigationController(_ navigationController: UINavigationController, didShow viewController: UIViewController, animated: Bool) {
        // A native back (the button, its long-press menu, a swipe) left a
        // screen of Kotlin's stack on top: Kotlin drops what was above it.
        if let top = (viewController as? ScreenController)?.entryId,
           let index = entryIDs.firstIndex(of: top),
           index < entryIDs.count - 1 {
            entryIDs.removeSubrange((index + 1)...)
            session.nativePopped(index: Int32(tabIndex), entryId: top)
        }
        applyPending()
    }

    // MARK: - UIGestureRecognizerDelegate

    func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
        guard viewControllers.count > 1, transitionCoordinator == nil else {
            return false
        }

        // The tutor's code blocks scroll sideways; only its edge swipes back.
        if #available(iOS 26.0, *), gestureRecognizer === interactiveContentPopGestureRecognizer {
            return (topViewController as? ScreenController)?.allowsContentSwipeBack ?? true
        }
        return true
    }

    // MARK: - Private

    private func applyPending() {
        guard let list = pending, transitionCoordinator == nil else {
            return
        }

        pending = nil
        let controllers = list.map(screenController(for:))
        let ids = Set(list.map(\.entryId))
        screens = screens.filter { ids.contains($0.key) }
        entryIDs = list.map(\.entryId)
        guard controllers != viewControllers else {
            return
        }

        setViewControllers(controllers, animated: view.window != nil && !viewControllers.isEmpty)
    }

    private func screenController(for screen: IosScreen) -> ScreenController {
        if let existing = screens[screen.entryId] {
            return existing
        }

        let controller = ScreenController(screen: screen, session: session)
        screens[screen.entryId] = controller
        return controller
    }

    // MARK: - Life cycle

    init(tab: Int, session: IosSession) {
        self.tabIndex = tab
        self.session = session
        super.init(nibName: nil, bundle: nil)
        delegate = self
        navigationBar.prefersLargeTitles = true
        navigationBar.tintColor = .white
        view.backgroundColor = .black
        interactivePopGestureRecognizer?.delegate = self
        if #available(iOS 26.0, *) {
            interactiveContentPopGestureRecognizer?.delegate = self
        }
    }

    @available(*, unavailable)
    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }
}

/// Hosts a tab's `TabStackController` in SwiftUI.
struct TabStackHost: UIViewControllerRepresentable {

    // MARK: - Properties

    private let controller: TabStackController

    // MARK: - Methods

    func makeUIViewController(context: Context) -> TabStackController {
        controller
    }

    func updateUIViewController(_ uiViewController: TabStackController, context: Context) {}

    // MARK: - Life cycle

    init(controller: TabStackController) {
        self.controller = controller
    }
}
