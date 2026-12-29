import AVKit
import Combine
import OSLog
import SwiftUI
import UIKit
import ComposeApp

private let nuvioBackgroundColor = UIColor(
    red: 0.051,
    green: 0.051,
    blue: 0.051,
    alpha: 1.0
)

private enum NuvioComposeHost {
    static let registerPlayerBridge: Void = {
        NuvioPlayerRegistration.register()
        AudioSyncNativeRegistration.register()
    }()

    static func wrap(
        _ contentController: UIViewController,
        backgroundColor: UIColor = nuvioBackgroundColor,
        disablesInteractiveContentPopGesture: Bool = false,
        ignoresSideSafeArea: Bool = false,
        verticalBar: VerticalBar? = nil,
        hinge: Hinge? = nil
    ) -> RootComposeViewController {
        _ = registerPlayerBridge
        contentController.view.backgroundColor = backgroundColor
        return RootComposeViewController(
            contentController: contentController,
            backgroundColor: backgroundColor,
            disablesInteractiveContentPopGesture: disablesInteractiveContentPopGesture,
            ignoresSideSafeArea: ignoresSideSafeArea,
            verticalBar: verticalBar,
            hinge: hinge
        )
    }
}

/// A navigation-neutral container for Compose. The MPV player is nested below the
/// Compose controller, so UIKit's immersive-system-UI queries need to be forwarded
/// to the deepest child that requests them.
final class RootComposeViewController: UIViewController {
    private let contentController: UIViewController
    private let backgroundColor: UIColor
    private let disablesInteractiveContentPopGesture: Bool
    private let ignoresSideSafeArea: Bool
    private let verticalBar: VerticalBar?
    private let hinge: Hinge?
    private var leadingConstraint: NSLayoutConstraint?
    private var trailingConstraint: NSLayoutConstraint?
    private var isHalfOpen = false
    private var foldBoundsSize = CGSize.zero
    private var composeSideInsets: EdgeInsets?

    init(
        contentController: UIViewController,
        backgroundColor: UIColor,
        disablesInteractiveContentPopGesture: Bool,
        ignoresSideSafeArea: Bool,
        verticalBar: VerticalBar?,
        hinge: Hinge?
    ) {
        self.contentController = contentController
        self.backgroundColor = backgroundColor
        self.disablesInteractiveContentPopGesture = disablesInteractiveContentPopGesture
        self.ignoresSideSafeArea = ignoresSideSafeArea
        self.verticalBar = verticalBar
        self.hinge = hinge
        super.init(nibName: nil, bundle: nil)
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()

        view.backgroundColor = backgroundColor
        view.isOpaque = backgroundColor != .clear
        contentController.view.backgroundColor = backgroundColor

        addChild(contentController)
        view.addSubview(contentController.view)
        contentController.view.translatesAutoresizingMaskIntoConstraints = false
        let leadingConstraint = contentController.view.leadingAnchor.constraint(equalTo: view.leadingAnchor)
        let trailingConstraint = contentController.view.trailingAnchor.constraint(equalTo: view.trailingAnchor)
        NSLayoutConstraint.activate([
            contentController.view.topAnchor.constraint(equalTo: view.topAnchor),
            contentController.view.bottomAnchor.constraint(equalTo: view.bottomAnchor),
            leadingConstraint,
            trailingConstraint,
        ])
        self.leadingConstraint = leadingConstraint
        self.trailingConstraint = trailingConstraint
        if #available(iOS 27.1, *) {
            registerForTraitChanges(UITraitCollection.systemTraitsAffectingVerticalBarEdge) {
                (controller: RootComposeViewController, _: UITraitCollection) in
                controller.updateVerticalBar()
            }
            if hinge != nil {
                view.addInteraction(UIHingeInteraction { [weak self] _, update in
                    self?.isHalfOpen = update.hinge?.status == .partiallyOpen
                    self?.updateFold()
                })
            }
        }
        contentController.didMove(toParent: self)
    }

    override func viewSafeAreaInsetsDidChange() {
        super.viewSafeAreaInsetsDidChange()
        updateVerticalBar()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        guard view.bounds.size != foldBoundsSize else { return }
        foldBoundsSize = view.bounds.size
        updateFold()
    }

    func setComposeSideInsets(_ insets: EdgeInsets, screen: String) {
        guard composeSideInsets?.leading != insets.leading ||
              composeSideInsets?.trailing != insets.trailing else { return }
        composeSideInsets = insets
        updateVerticalBar()
        #if DEBUG
        Logger(subsystem: "com.javsiosapp.app", category: "ComposeSafeArea")
            .notice("\(screen, privacy: .public): Compose side insets leading=\(insets.leading) trailing=\(insets.trailing)")
        #endif
    }

    private func updateFold() {
        guard let hinge else { return }
        guard #available(iOS 27.1, *), isHalfOpen,
              let fold = view.reservedRegions(kind: .division).first(where: { $0.frame.width > $0.frame.height })
        else {
            hinge.clear()
            return
        }
        hinge.update(top: Double(fold.frame.minY), bottom: Double(fold.frame.maxY))
    }

    private func updateVerticalBar() {
        let insets = composeSideInsets.map {
            NSDirectionalEdgeInsets(top: 0, leading: $0.leading, bottom: 0, trailing: $0.trailing)
        } ?? verticalBarInsets
        if let verticalBar {
            let safeArea = sideSafeAreaInsets
            verticalBar.update(
                start: Double(insets.leading),
                end: Double(insets.trailing),
                safeStart: Double(safeArea.leading),
                safeEnd: Double(safeArea.trailing)
            )
        } else {
            leadingConstraint?.constant = insets.leading
            trailingConstraint?.constant = -insets.trailing
        }
    }

    private var verticalBarInsets: NSDirectionalEdgeInsets {
        guard #available(iOS 27.1, *) else { return .zero }
        let insets = view.safeAreaInsets
        let isRightToLeft = view.effectiveUserInterfaceLayoutDirection == .rightToLeft
        switch traitCollection.verticalBarEdge {
        case .leading:
            return NSDirectionalEdgeInsets(top: 0, leading: isRightToLeft ? insets.right : insets.left, bottom: 0, trailing: 0)
        case .trailing:
            return NSDirectionalEdgeInsets(top: 0, leading: 0, bottom: 0, trailing: isRightToLeft ? insets.left : insets.right)
        default:
            return .zero
        }
    }

    private var sideSafeAreaInsets: NSDirectionalEdgeInsets {
        guard !ignoresSideSafeArea else { return .zero }
        let insets = view.safeAreaInsets
        let isRightToLeft = view.effectiveUserInterfaceLayoutDirection == .rightToLeft
        return NSDirectionalEdgeInsets(
            top: 0,
            leading: isRightToLeft ? insets.right : insets.left,
            bottom: 0,
            trailing: isRightToLeft ? insets.left : insets.right
        )
    }

    override var childForHomeIndicatorAutoHidden: UIViewController? {
        nil
    }

    override var childForScreenEdgesDeferringSystemGestures: UIViewController? {
        nil
    }

    override var childForStatusBarHidden: UIViewController? {
        nil
    }

    override var prefersHomeIndicatorAutoHidden: Bool {
        SystemUI.shared.activePlayer?.prefersHomeIndicatorAutoHidden
            ?? immersiveController(in: contentController)?.prefersHomeIndicatorAutoHidden
            ?? false
    }

    override var preferredScreenEdgesDeferringSystemGestures: UIRectEdge {
        SystemUI.shared.activePlayer?.preferredScreenEdgesDeferringSystemGestures
            ?? immersiveController(in: contentController)?.preferredScreenEdgesDeferringSystemGestures
            ?? []
    }

    override var prefersStatusBarHidden: Bool {
        SystemUI.shared.activePlayer?.prefersStatusBarHidden
            ?? immersiveController(in: contentController)?.prefersStatusBarHidden
            ?? false
    }

    override var preferredStatusBarUpdateAnimation: UIStatusBarAnimation {
        .fade
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        configureBackGestures(isVisible: true)
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        configureBackGestures(isVisible: true)
    }

    override func viewWillDisappear(_ animated: Bool) {
        configureBackGestures(isVisible: false)
        super.viewWillDisappear(animated)
    }

    func refreshImmersiveSystemUI() {
        setNeedsUpdateOfHomeIndicatorAutoHidden()
        setNeedsUpdateOfScreenEdgesDeferringSystemGestures()
        setNeedsStatusBarAppearanceUpdate()
    }

    private func configureBackGestures(isVisible: Bool) {
        if #available(iOS 26.0, *) {
            navigationController?.interactiveContentPopGestureRecognizer?.isEnabled = false
        }
        navigationController?.interactivePopGestureRecognizer?.isEnabled =
            isVisible ? !disablesInteractiveContentPopGesture : true
    }

    private func immersiveController(in controller: UIViewController?) -> UIViewController? {
        guard let controller else { return nil }

        if controller.prefersHomeIndicatorAutoHidden ||
            !controller.preferredScreenEdgesDeferringSystemGestures.isEmpty ||
            controller.prefersStatusBarHidden {
            return controller
        }

        if let presented = immersiveController(in: controller.presentedViewController) {
            return presented
        }

        for child in controller.children.reversed() {
            if let immersiveChild = immersiveController(in: child) {
                return immersiveChild
            }
        }

        return nil
    }
}

// MARK: - UIKit fallback

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        NuvioComposeHost.wrap(MainViewControllerKt.MainViewController())
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

// MARK: - Native iOS navigation

@available(iOS 16.0, *)
struct RouteWrapper: Hashable, Identifiable {
    let id = UUID()
    let route: AppRoute

    static func == (lhs: RouteWrapper, rhs: RouteWrapper) -> Bool {
        lhs.id == rhs.id
    }

    func hash(into hasher: inout Hasher) {
        hasher.combine(id)
    }
}

@available(iOS 16.0, *)
@MainActor
final class TabNavigationCoordinator: ObservableObject {
    @Published var path: [RouteWrapper] = []

    func push(_ route: AppRoute, launchSingleTop: Bool) {
        if launchSingleTop,
           path.last?.route.navigationIdentity == route.navigationIdentity {
            AppKt.disposeRoute(route: route)
            return
        }
        path.append(RouteWrapper(route: route))
    }

    func pop() {
        guard !path.isEmpty else { return }
        var updatedPath = path
        updatedPath.removeLast()
        setPath(updatedPath)
    }

    func replace(_ route: AppRoute) {
        var updatedPath = path
        if updatedPath.isEmpty {
            updatedPath.append(RouteWrapper(route: route))
        } else {
            updatedPath[updatedPath.index(before: updatedPath.endIndex)] = RouteWrapper(route: route)
        }
        setPath(updatedPath)
    }

    func popToRoot() {
        setPath([])
    }

    /// Used by NavigationStack's path binding so interactive swipe-back and
    /// programmatic mutations share the same Kotlin route-disposal behavior.
    func setPath(_ newPath: [RouteWrapper]) {
        let retainedIDs = Set(newPath.map(\.id))
        let removedRoutes = path
            .filter { !retainedIDs.contains($0.id) }
            .map(\.route)

        path = newPath
        removedRoutes.forEach { AppKt.disposeRoute(route: $0) }
    }
}

@available(iOS 16.0, *)
enum NuvioAppTab: String, CaseIterable, Hashable {
    case home = "Home"
    case search = "Search"
    case library = "Library"
    case liveTv = "LiveTv"
    case sports = "Sports"
    case nuTube = "NuTube"
    case music = "Music"
    case profile = "Settings"

    var fallbackTitle: String {
        String(localized: String.LocalizationValue(rawValue))
    }

    static func from(kotlinName: String?) -> NuvioAppTab? {
        switch kotlinName?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() {
        case "home": return .home
        case "search": return .search
        case "library": return .library
        case "livetv", "live_tv": return .liveTv
        case "sports": return .sports
        case "nutube", "videos": return .nuTube
        case "music": return .music
        case "settings", "profile": return .profile
        default: return nil
        }
    }

    static func rootTabs(
        showLiveTv: Bool,
        showSports: Bool,
        showNuTube: Bool,
        showMusic: Bool,
        nativeTabOrder: String
    ) -> [NuvioAppTab] {
        // Search and Library come with the order, unless they were switched off.
        let fallback: [NuvioAppTab] = [.home] +
            (showLiveTv ? [.liveTv] : []) +
            (showSports ? [.sports] : []) +
            (showNuTube ? [.nuTube] : []) +
            (showMusic ? [.music] : [])
        let available = Set(fallback + [.search, .library])
        let requested = nativeTabOrder
            .split(separator: ",")
            .compactMap { from(kotlinName: String($0)) }
            .filter { $0 != .profile && available.contains($0) }
        let ordered = ([.home] + requested + fallback).reduce(into: [NuvioAppTab]()) { tabs, tab in
            if available.contains(tab) && !tabs.contains(tab) { tabs.append(tab) }
        }
        return ordered + [.profile]
    }

    /// Switched off, these pages leave the menu but still open from elsewhere, such as Downloads in Library.
    var opensWhenOff: Bool { self == .search || self == .library }

    static func selectionAfterVisibilityChange(
        _ selectedTab: NuvioAppTab,
        showLiveTv: Bool,
        showSports: Bool,
        showNuTube: Bool,
        showMusic: Bool,
        nativeTabOrder: String
    ) -> NuvioAppTab {
        let tabs = rootTabs(
            showLiveTv: showLiveTv,
            showSports: showSports,
            showNuTube: showNuTube,
            showMusic: showMusic,
            nativeTabOrder: nativeTabOrder
        )
        guard !tabs.contains(selectedTab), !selectedTab.opensWhenOff else { return selectedTab }
        if selectedTab == .sports, showLiveTv { return .liveTv }
        if selectedTab == .liveTv, showSports { return .sports }
        return .home
    }

    var iconAssetName: String {
        switch self {
        case .home: return "NuvioTabHome"
        case .search: return "NuvioTabSearch"
        case .library: return "NuvioTabLibrary"
        case .liveTv: return "NuvioTabLiveTV"
        case .sports: return "NuvioTabSports"
        case .nuTube: return "NuvioTabNuTube"
        case .music: return "NuvioTabMusic"
        case .profile: return "NuvioTabProfile"
        }
    }

    var fallbackSystemImage: String {
        switch self {
        case .home: return "house.fill"
        case .search: return "magnifyingglass"
        case .library: return "rectangle.stack.fill"
        case .liveTv: return "tv.fill"
        case .sports: return "sportscourt.fill"
        case .nuTube: return "play.rectangle.fill"
        case .music: return "music.note"
        case .profile: return "person.crop.circle.fill"
        }
    }
}

private enum NuvioNativeTabIcon {
    private static let legacyStaticIconSize = CGSize(width: 25, height: 25)

    static func image(for tab: NuvioAppTab) -> UIImage {
        if let asset = UIImage(named: tab.iconAssetName) {
            return UIGraphicsImageRenderer(size: legacyStaticIconSize).image { _ in
                asset
                    .withRenderingMode(.alwaysOriginal)
                    .draw(in: CGRect(origin: .zero, size: legacyStaticIconSize))
            }.withRenderingMode(.alwaysTemplate)
        }

        return (UIImage(systemName: tab.fallbackSystemImage) ?? UIImage())
            .withRenderingMode(.alwaysTemplate)
    }
}

@available(iOS 16.0, *)
final class PhoneMenuStore: ObservableObject {
    private static let chromeDidChange = Notification.Name("NuvioNativeTabChromeDidChange")
    private static let accentKey = "NuvioNativeTabAccentColor"

    /// True while the phone's bottom menu is one small button; the rule is in PhoneMenuBar.kt.
    @Published private(set) var isMenuSmall = false
    @Published private(set) var accentColor = UIColor(
        red: 0.96,
        green: 0.96,
        blue: 0.96,
        alpha: 1
    )

    private var observer: NSObjectProtocol?

    init() {
        observer = NotificationCenter.default.addObserver(
            forName: Self.chromeDidChange,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            guard let self else { return }
            // The menu changes size often: nothing else needs a redraw then.
            let isSmall = NativeTabBridgeKt.nativeMenuBarIsSmall()
            if isSmall != self.isMenuSmall {
                self.isMenuSmall = isSmall
            } else {
                self.reload()
            }
        }
        reload()
    }

    deinit {
        if let observer {
            NotificationCenter.default.removeObserver(observer)
        }
    }

    private func reload() {
        let defaults = UserDefaults.standard
        accentColor = UIColor(hexString: defaults.string(forKey: Self.accentKey))
            ?? UIColor(red: 0.96, green: 0.96, blue: 0.96, alpha: 1)
    }
}

@available(iOS 16.0, *)
@MainActor
final class AppNavigationCoordinator: ObservableObject {
    @Published var selectedTab: NuvioAppTab = .home {
        didSet {
            if usesSingleTabletRoot {
                appGateController.selectTabletTab(tabName: selectedTab.rawValue)
            }
        }
    }

    var usesSingleTabletRoot: Bool {
        UIDevice.current.userInterfaceIdiom == .pad && appGateController.useSingleTabletRoot
    }
    @Published private(set) var isMainContentMounted = false
    @Published private(set) var isMainContentVisible = false
    @Published private(set) var isAppReady = false
    @Published private(set) var visibleTabs = NuvioAppTab.rootTabs(
        showLiveTv: false,
        showSports: false,
        showNuTube: false,
        showMusic: false,
        nativeTabOrder: "Home,Search,Library"
    )
    @Published private var localizedTabTitles: [NuvioAppTab: String] = [:]
    @Published private(set) var localizedSwitchProfileTitle = ""
    @Published private(set) var localizedAddProfileTitle = ""
    @Published var isProfileSwitcherPresented = false

    // Keep the player in one native host outside the tab navigation stacks.
    // Minimizing must not remove the Compose screen or its MPV session.
    struct HostedPlayer {
        let wrapper: RouteWrapper
        let origin: TabNavigationCoordinator
    }
    @Published private(set) var hostedPlayer: HostedPlayer?

    func closeHostedPlayer(expectedID: UUID? = nil) {
        guard let player = hostedPlayer, expectedID == nil || player.wrapper.id == expectedID else { return }
        // Stop the previous session before another playback surface can start.
        (SystemUI.shared.activePlayer as? MPVPlayerViewController)?.pausePlayback()
        hostedPlayer = nil
        SystemUI.shared.setHostedPlayer(false)
        AppKt.disposeRoute(route: player.wrapper.route)
    }

    private func showHostedPlayer(_ route: PlayerRoute, origin: TabNavigationCoordinator, launchSingleTop: Bool) {
        if launchSingleTop, hostedPlayer?.wrapper.route.navigationIdentity == route.navigationIdentity {
            // The same route is already playing; don't create a second engine.
            return
        }
        closeHostedPlayer()
        SystemUI.shared.setHostedPlayer(true)
        hostedPlayer = HostedPlayer(wrapper: RouteWrapper(route: route), origin: origin)
    }

    let homeCoordinator = TabNavigationCoordinator()
    let searchCoordinator = TabNavigationCoordinator()
    let libraryCoordinator = TabNavigationCoordinator()
    let liveTvCoordinator = TabNavigationCoordinator()
    let sportsCoordinator = TabNavigationCoordinator()
    let nuTubeCoordinator = TabNavigationCoordinator()
    let musicCoordinator = TabNavigationCoordinator()
    let settingsCoordinator = TabNavigationCoordinator()
    let appGateController = AppGateController()
    let profileSwitcherController = NativeProfileSwitcherController()
    private var allCoordinators: [TabNavigationCoordinator] {
        [homeCoordinator, searchCoordinator, libraryCoordinator, liveTvCoordinator, sportsCoordinator, nuTubeCoordinator, musicCoordinator, settingsCoordinator]
    }

    func coordinator(for tab: NuvioAppTab) -> TabNavigationCoordinator {
        switch tab {
        case .home: return homeCoordinator
        case .search: return searchCoordinator
        case .library: return libraryCoordinator
        case .liveTv: return liveTvCoordinator
        case .sports: return sportsCoordinator
        case .nuTube: return nuTubeCoordinator
        case .music: return musicCoordinator
        case .profile: return settingsCoordinator
        }
    }

    func activateTab(named tabName: String) {
        guard let tab = NuvioAppTab.from(kotlinName: tabName) else { return }
        guard visibleTabs.contains(tab) || tab.opensWhenOff else { return }
        if tab == .home || isAppReady {
            selectTab(tab)
            NativeTabBridgeKt.nativeTabSelect(tabName: tab.rawValue)
        }
    }

    func selectTab(_ tab: NuvioAppTab) {
        guard visibleTabs.contains(tab) || tab.opensWhenOff else { return }
        if tab == .sports || tab == .profile {
            coordinator(for: tab).popToRoot()
        }
        selectedTab = tab
    }

    func title(for tab: NuvioAppTab) -> String {
        localizedTabTitles[tab] ?? tab.fallbackTitle
    }

    func updateTabTitles(
        home: String,
        search: String,
        library: String,
        profile: String,
        switchProfile: String,
        addProfile: String,
        liveTv: String,
        sports: String,
        nuTube: String,
        music: String,
        showLiveTv: Bool,
        showSports: Bool,
        showNuTube: Bool,
        showMusic: Bool,
        nativeTabOrder: String
    ) {
        localizedTabTitles = [
            .home: home,
            .search: search,
            .library: library,
            .liveTv: liveTv,
            .sports: sports,
            .nuTube: nuTube,
            .music: music,
            .profile: profile,
        ]
        let rootTabs = NuvioAppTab.rootTabs(
            showLiveTv: showLiveTv,
            showSports: showSports,
            showNuTube: showNuTube,
            showMusic: showMusic,
            nativeTabOrder: nativeTabOrder
        )
        visibleTabs = rootTabs
        selectedTab = NuvioAppTab.selectionAfterVisibilityChange(
            selectedTab,
            showLiveTv: showLiveTv,
            showSports: showSports,
            showNuTube: showNuTube,
            showMusic: showMusic,
            nativeTabOrder: nativeTabOrder
        )
        localizedSwitchProfileTitle = switchProfile
        localizedAddProfileTitle = addProfile
    }

    func updateAppReady(_ ready: Bool) {
        isAppReady = ready
        if !ready {
            closeHostedPlayer()
            isProfileSwitcherPresented = false
            allCoordinators.forEach { $0.popToRoot() }
        }
    }

    func setMainContentMounted(_ mounted: Bool) {
        isMainContentMounted = mounted
        if !mounted {
            closeHostedPlayer()
            isMainContentVisible = false
            selectedTab = .home
        }
    }

    func setMainContentVisible(_ visible: Bool) {
        isMainContentVisible = visible
    }

    func openProfileManagement() {
        isProfileSwitcherPresented = false
        profileSwitcherController.requestManageProfiles()
    }

    func tab(for target: TabNavigationCoordinator) -> NuvioAppTab? {
        NuvioAppTab.allCases.first { coordinator(for: $0) === target }
    }

    func push(
        _ route: AppRoute,
        from origin: TabNavigationCoordinator,
        launchSingleTop: Bool
    ) {
        guard isAppReady else {
            AppKt.disposeRoute(route: route)
            return
        }
        let preferredTab = NuvioAppTab.from(kotlinName: route.preferredTabName)
            .flatMap { visibleTabs.contains($0) ? $0 : nil }
        let originTab = tab(for: origin).flatMap { visibleTabs.contains($0) ? $0 : nil }
        let targetTab = preferredTab ?? originTab ?? selectedTab
        let target = coordinator(for: targetTab)
        selectedTab = targetTab
        if let playerRoute = route as? PlayerRoute {
            showHostedPlayer(playerRoute, origin: target, launchSingleTop: launchSingleTop)
        } else {
            // A game's page from a tapped notification comes while a player covers everything; a minimized one stays.
            if route is LiveTvMultiviewRoute || route is BigPlaysRoute ||
                (route is LiveTvSportsGameRoute && !SystemUI.shared.isPlayerMinimized) { closeHostedPlayer() }
            target.push(route, launchSingleTop: launchSingleTop)
        }
    }

    func replace(_ route: AppRoute, in target: TabNavigationCoordinator) {
        guard isAppReady else {
            AppKt.disposeRoute(route: route)
            return
        }
        if let targetTab = tab(for: target) {
            selectedTab = targetTab
        }
        if let playerRoute = route as? PlayerRoute {
            // A resolved StreamRoute is replaced, just as in the old stack.
            target.pop()
            showHostedPlayer(playerRoute, origin: target, launchSingleTop: false)
        } else {
            if route is LiveTvMultiviewRoute || route is BigPlaysRoute { closeHostedPlayer() }
            target.replace(route)
        }
    }
}

/// Keep the native safe frame and the expanded Compose canvas in the same
/// coordinate space. Compose only needs padding where the canvas crosses it.
private struct FullWidthComposeHost<Content: View>: View {
    @Environment(\.layoutDirection) private var layoutDirection
    let verticalEdges: Edge.Set
    @ViewBuilder let content: (EdgeInsets) -> Content

    var body: some View {
        GeometryReader { container in
            GeometryReader { canvas in
                content(sideInsets(container: container, canvas: canvas))
            }
            .ignoresSafeArea(.container, edges: verticalEdges.union(.horizontal))
        }
    }

    private func sideInsets(container: GeometryProxy, canvas: GeometryProxy) -> EdgeInsets {
        let frame = container.frame(in: .global)
        let expanded = canvas.frame(in: .global)
        let isRightToLeft = layoutDirection == .rightToLeft
        // The outer reader's frame already stops at the horizontal safe area.
        // The frame differences measure only the space reclaimed by the inner reader.
        let left = max(0, frame.minX - expanded.minX)
        let right = max(0, expanded.maxX - frame.maxX)

        return EdgeInsets(
            top: 0,
            leading: isRightToLeft ? right : left,
            bottom: 0,
            trailing: isRightToLeft ? left : right
        )
    }
}

@available(iOS 16.0, *)
struct NativeNavComposeView: UIViewControllerRepresentable {
    let tab: NuvioAppTab
    let usesNativeTabBar: Bool
    let usesTabletFloatingTabBar: Bool
    let coordinator: TabNavigationCoordinator
    let appCoordinator: AppNavigationCoordinator
    let sideInsets: EdgeInsets

    // Compose keeps these callbacks for the lifetime of the controller.
    // A shared root must route actions to the currently selected stack.
    private var navigationTarget: TabNavigationCoordinator {
        appCoordinator.usesSingleTabletRoot
            ? appCoordinator.coordinator(for: appCoordinator.selectedTab)
            : coordinator
    }

    func makeUIViewController(context: Context) -> RootComposeViewController {
        let verticalBar = VerticalBar()
        let controller = MainViewControllerKt.MainViewController(
            initialTabName: appCoordinator.usesSingleTabletRoot ? NuvioAppTab.home.rawValue : tab.rawValue,
            useNativeTabBar: usesNativeTabBar,
            useTabletFloatingTabBar: usesTabletFloatingTabBar,
            onNavigate: { route, launchSingleTop in
                appCoordinator.push(
                    route,
                    from: navigationTarget,
                    launchSingleTop: launchSingleTop.boolValue
                )
            },
            onGoBack: {
                navigationTarget.pop()
            },
            onReplace: { route in
                appCoordinator.replace(route, in: navigationTarget)
            },
            onActivate: { tabName in
                appCoordinator.activateTab(named: tabName)
            },
            onTabTitles: { home, search, library, profile, switchProfile, addProfile, liveTv, sports, nuTube, music, showLiveTv, showSports, showNuTube, showMusic, nativeTabOrder in
                appCoordinator.updateTabTitles(
                    home: home,
                    search: search,
                    library: library,
                    profile: profile,
                    switchProfile: switchProfile,
                    addProfile: addProfile,
                    liveTv: liveTv,
                    sports: sports,
                    nuTube: nuTube,
                    music: music,
                    showLiveTv: showLiveTv.boolValue,
                    showSports: showSports.boolValue,
                    showNuTube: showNuTube.boolValue,
                    showMusic: showMusic.boolValue,
                    nativeTabOrder: nativeTabOrder
                )
            },
            appGateController: appCoordinator.appGateController,
            verticalBar: verticalBar
        )
        let host = NuvioComposeHost.wrap(controller, verticalBar: verticalBar)
        host.setComposeSideInsets(sideInsets, screen: tab.rawValue)
        return host
    }

    func updateUIViewController(_ uiViewController: RootComposeViewController, context: Context) {
        uiViewController.setComposeSideInsets(sideInsets, screen: tab.rawValue)
    }
}

@available(iOS 16.0, *)
struct AppGateComposeView: UIViewControllerRepresentable {
    let appCoordinator: AppNavigationCoordinator

    func makeUIViewController(context: Context) -> UIViewController {
        let verticalBar = VerticalBar()
        let controller = MainViewControllerKt.AppGateViewController(
            appGateController: appCoordinator.appGateController,
            nativeProfileSwitcherController: appCoordinator.profileSwitcherController,
            onActivate: { tabName in
                appCoordinator.activateTab(named: tabName)
            },
            onAppReady: { ready in
                appCoordinator.updateAppReady(ready.boolValue)
            },
            onMainContentMountChanged: { mounted in
                appCoordinator.setMainContentMounted(mounted.boolValue)
            },
            onMainContentVisibleChanged: { visible in
                appCoordinator.setMainContentVisible(visible.boolValue)
            },
            verticalBar: verticalBar
        )
        controller.view.isOpaque = false
        return NuvioComposeHost.wrap(controller, backgroundColor: .clear, verticalBar: verticalBar)
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

@available(iOS 16.0, *)
struct DetailComposeView: UIViewControllerRepresentable {
    let route: AppRoute
    let coordinator: TabNavigationCoordinator
    let appCoordinator: AppNavigationCoordinator
    let sideInsets: EdgeInsets
    let libraryToolbarItem: LibraryToolbarItem
    var hostedPlayerID: UUID? = nil

    func makeUIViewController(context: Context) -> RootComposeViewController {
        let verticalBar = VerticalBar()
        let hinge = Hinge()
        let controller = MainViewControllerKt.ScreenViewController(
            route: route,
            onNavigate: { newRoute, launchSingleTop in
                if let hostedPlayerID {
                    appCoordinator.closeHostedPlayer(expectedID: hostedPlayerID)
                }
                appCoordinator.push(
                    newRoute,
                    from: coordinator,
                    launchSingleTop: launchSingleTop.boolValue
                )
            },
            onGoBack: {
                if let hostedPlayerID {
                    appCoordinator.closeHostedPlayer(expectedID: hostedPlayerID)
                } else {
                    coordinator.pop()
                }
            },
            onReplace: { newRoute in
                if let hostedPlayerID {
                    appCoordinator.closeHostedPlayer(expectedID: hostedPlayerID)
                    appCoordinator.push(newRoute, from: coordinator, launchSingleTop: false)
                } else {
                    appCoordinator.replace(newRoute, in: coordinator)
                }
            },
            onActivate: { tabName in
                appCoordinator.activateTab(named: tabName)
            },
            appGateController: appCoordinator.appGateController,
            verticalBar: verticalBar,
            hinge: hinge,
            libraryToolbarItem: libraryToolbarItem
        )
        let host = NuvioComposeHost.wrap(
            controller,
            disablesInteractiveContentPopGesture: route is PlayerRoute,
            ignoresSideSafeArea: route is PlayerRoute,
            verticalBar: verticalBar,
            hinge: route is PlayerRoute ? hinge : nil
        )
        host.setComposeSideInsets(sideInsets, screen: route.title ?? "Detail")
        return host
    }

    func updateUIViewController(_ uiViewController: RootComposeViewController, context: Context) {
        uiViewController.setComposeSideInsets(sideInsets, screen: route.title ?? "Detail")
    }
}

@available(iOS 16.0, *)
struct TabContentView: View {
    let tab: NuvioAppTab
    let usesNativeTabBar: Bool
    let usesTabletFloatingTabBar: Bool
    @ObservedObject var coordinator: TabNavigationCoordinator
    @ObservedObject var appCoordinator: AppNavigationCoordinator

    var body: some View {
        NavigationStack(
            path: Binding(
                get: { coordinator.path },
                set: { coordinator.setPath($0) }
            )
        ) {
            // On the phone the menu floats over the page; Compose keeps its room free at the end of the lists.
            FullWidthComposeHost(verticalEdges: usesNativeTabBar ? [.top, .bottom] : .top) { sideInsets in
                NativeNavComposeView(
                    tab: tab,
                    usesNativeTabBar: usesNativeTabBar,
                    usesTabletFloatingTabBar: usesTabletFloatingTabBar,
                    coordinator: coordinator,
                    appCoordinator: appCoordinator,
                    sideInsets: sideInsets
                )
            }
            .navigationTitle(appCoordinator.title(for: tab))
            .navigationBarHidden(true)
            .navigationDestination(for: RouteWrapper.self) { wrapper in
                if appCoordinator.selectedTab == tab {
                    DetailDestinationView(
                        wrapper: wrapper,
                        coordinator: coordinator,
                        appCoordinator: appCoordinator
                    )
                    // A native replace keeps the same NavigationStack depth.
                    // Keying by the wrapper forces SwiftUI to replace the
                    // embedded Compose controller instead of reusing the old
                    // screen with the new route's toolbar preferences.
                    .id(wrapper.id)
                } else {
                    Color.clear
                }
            }
        }
    }
}

@available(iOS 16.0, *)
private struct NativeToolbarReadabilityFade: View {
    var body: some View {
        Rectangle()
            .fill(
                LinearGradient(
                    stops: [
                        .init(color: Color(uiColor: nuvioBackgroundColor), location: 0),
                        .init(color: Color(uiColor: nuvioBackgroundColor).opacity(0.78), location: 0.55),
                        .init(color: Color(uiColor: nuvioBackgroundColor).opacity(0), location: 1),
                    ],
                    startPoint: .top,
                    endPoint: .bottom
                )
            )
            .frame(height: 120)
            .ignoresSafeArea(edges: .top)
            .allowsHitTesting(false)
            .accessibilityHidden(true)
    }
}

@available(iOS 16.0, *)
private struct DetailDestinationView: View {
    let wrapper: RouteWrapper
    @ObservedObject var coordinator: TabNavigationCoordinator
    @ObservedObject var appCoordinator: AppNavigationCoordinator
    @StateObject private var libraryToolbar = LibraryToolbarModel()

    private var usesComposeNavigationHeader: Bool {
        wrapper.route is DetailRoute || wrapper.route is StreamRoute
    }

    private var respectsNativeNavigationSafeArea: Bool {
        wrapper.route is FolderDetailRoute && !hidesNativeNavigationBar
    }

    private var hidesNativeNavigationBar: Bool {
        wrapper.route.hidesNavigationBar
    }

    private var showsReadabilityFade: Bool {
        !hidesNativeNavigationBar && !usesComposeNavigationHeader && !(wrapper.route is CalendarRoute)
    }

    private var content: some View {
        ZStack(alignment: .top) {
            FullWidthComposeHost(
                verticalEdges: respectsNativeNavigationSafeArea ? .bottom : [.top, .bottom]
            ) { sideInsets in
                DetailComposeView(
                    route: wrapper.route,
                    coordinator: coordinator,
                    appCoordinator: appCoordinator,
                    sideInsets: sideInsets,
                    libraryToolbarItem: libraryToolbar.item
                )
            }

            if showsReadabilityFade {
                NativeToolbarReadabilityFade()
            }
        }
        .navigationTitle(wrapper.route.title ?? "")
        .navigationBarTitleDisplayMode(.inline)
        .toolbarRole(usesComposeNavigationHeader ? .editor : .automatic)
        .toolbar {
            if usesComposeNavigationHeader {
                ToolbarItem(placement: .principal) {
                    Color.clear.frame(width: 1, height: 1)
                }
            }
            if libraryToolbar.isVisible {
                ToolbarItem(placement: .primaryAction) {
                    Button {
                        libraryToolbar.item.toggle()
                    } label: {
                        Label(
                            libraryToolbar.label,
                            image: libraryToolbar.isSaved ? "Bookmark" : "Add"
                        )
                    }
                }
            }
            if wrapper.route is CalendarRoute {
                ToolbarItem(placement: .primaryAction) {
                    CalendarViewModeButton()
                }
            }
        }
        .toolbar(.hidden, for: .tabBar)
        .toolbar(
            hidesNativeNavigationBar ? Visibility.hidden : Visibility.visible,
            for: .navigationBar
        )
        .verticalBarDisabled(wrapper.route is PlayerRoute)
    }

    @ViewBuilder
    var body: some View {
        if #available(iOS 26.0, *), !usesComposeNavigationHeader {
            content.navigationSubtitle(wrapper.route.subtitle ?? "")
        } else {
            content
        }
    }
}

@available(iOS 16.0, *)
private final class LibraryToolbarModel: ObservableObject {
    let item = LibraryToolbarItem()
    @Published private(set) var isVisible = false
    @Published private(set) var isSaved = false
    @Published private(set) var label = ""

    init() {
        item.observe { [weak self] in
            guard let self else { return }
            isVisible = item.isVisible
            isSaved = item.isSaved
            label = item.label
        }
    }
}

@available(iOS 16.0, *)
private struct CalendarViewModeButton: View {
    @State private var showsAgenda = CalendarRepository.shared.viewMode() == CalendarViewMode.agenda

    var body: some View {
        Button {
            showsAgenda = CalendarRepository.shared.toggleViewMode() == CalendarViewMode.agenda
        } label: {
            Image(showsAgenda ? "CalendarMonth" : "ViewAgenda")
        }
    }
}

private extension View {
    @ViewBuilder
    func verticalBarDisabled(_ disabled: Bool) -> some View {
        if #available(iOS 27.1, *) {
            // Vary the modifier value, not the enclosing SwiftUI branch: the
            // hosted playback controller must retain its identity during PiP.
            toolbarVerticalBehavior(disabled ? .disabled : .automatic)
        } else {
            self
        }
    }
}

private struct NativeProfileItem: Identifiable, Equatable {
    let id: Int32
    let name: String
    let avatarColor: UIColor
    let avatarBackgroundColor: UIColor
    let avatarURL: URL?
    let pinEnabled: Bool
    let active: Bool

    init(_ option: NativeProfileOption) {
        id = option.profileIndex
        name = option.name
        avatarColor = UIColor(hexString: option.avatarColorHex)
            ?? UIColor(red: 30 / 255, green: 136 / 255, blue: 229 / 255, alpha: 1)
        avatarBackgroundColor = UIColor(hexString: option.avatarBackgroundColorHex)
            ?? avatarColor.withAlphaComponent(0.16)
        avatarURL = option.avatarImageUrl.flatMap(URL.init(string:))
        pinEnabled = option.pinEnabled
        active = option.active
    }
}

@MainActor
private final class NativeProfileSwitcherViewModel: ObservableObject {
    @Published private(set) var profiles: [NativeProfileItem] = []
    @Published private(set) var isLoaded = false
    @Published private(set) var canAddProfile = false
    @Published var lockedProfile: NativeProfileItem?
    @Published var pin = ""
    @Published var errorMessage: String?
    @Published private(set) var isSubmitting = false

    private let controller: NativeProfileSwitcherController

    init(controller: NativeProfileSwitcherController) {
        self.controller = controller
        apply(controller.currentState())
    }

    func startObserving() {
        controller.observeState { [weak self] state in
            self?.apply(state)
        }
    }

    func stopObserving() {
        controller.stopObserving()
    }

    func choose(_ profile: NativeProfileItem, onComplete: @escaping () -> Void) {
        if profile.pinEnabled && !profile.active {
            lockedProfile = profile
            pin = ""
            errorMessage = nil
        } else {
            submit(profile, pin: nil, onComplete: onComplete)
        }
    }

    func updatePin(_ value: String) {
        pin = String(value.filter(\.isNumber).prefix(4))
        errorMessage = nil
    }

    func unlock(onComplete: @escaping () -> Void) {
        guard let lockedProfile, pin.count == 4 else { return }
        submit(lockedProfile, pin: pin, onComplete: onComplete)
    }

    func cancelUnlock() {
        lockedProfile = nil
        pin = ""
        errorMessage = nil
    }

    private func apply(_ state: NativeProfileSwitcherState) {
        profiles = state.profiles.map(NativeProfileItem.init)
        isLoaded = state.isLoaded
        canAddProfile = state.canAddProfile
    }

    private func submit(
        _ profile: NativeProfileItem,
        pin: String?,
        onComplete: @escaping () -> Void
    ) {
        guard !isSubmitting else { return }
        isSubmitting = true
        errorMessage = nil
        controller.chooseProfile(profileIndex: profile.id, pin: pin) { [weak self] result in
            Task { @MainActor [weak self] in
                guard let self else { return }
                self.isSubmitting = false
                if result.unlocked {
                    onComplete()
                } else if let message = result.message, !message.isEmpty {
                    self.errorMessage = message
                } else if result.retryAfterSeconds > 0 {
                    self.errorMessage = "Try again in \(result.retryAfterSeconds) seconds."
                } else {
                    self.errorMessage = "Incorrect PIN."
                }
            }
        }
    }
}

private struct NativeProfileAvatarView: View {
    let profile: NativeProfileItem

    var body: some View {
        ZStack {
            Circle().fill(Color(uiColor: profile.avatarBackgroundColor))
            if let avatarURL = profile.avatarURL {
                AsyncImage(url: avatarURL) { phase in
                    if let image = phase.image {
                        image
                            .resizable()
                            .scaledToFill()
                    } else {
                        initial
                    }
                }
            } else {
                initial
            }
        }
        .clipShape(Circle())
        .overlay {
            Circle().strokeBorder(
                Color(uiColor: profile.avatarColor).opacity(profile.active ? 1 : 0.45),
                lineWidth: profile.active ? 2.5 : 1.5
            )
        }
    }

    private var initial: some View {
        Text(profile.name.trimmingCharacters(in: .whitespacesAndNewlines).prefix(1).uppercased())
            .font(.system(size: 20, weight: .bold, design: .rounded))
            .foregroundStyle(Color(uiColor: profile.avatarColor))
    }
}

@available(iOS 16.0, *)
private struct NativeProfileSwitcherView: View {
    @Environment(\.dismiss) private var dismiss
    @StateObject private var model: NativeProfileSwitcherViewModel
    let title: String
    let addProfileTitle: String
    let onManageProfiles: () -> Void

    init(
        controller: NativeProfileSwitcherController,
        title: String,
        addProfileTitle: String,
        onManageProfiles: @escaping () -> Void
    ) {
        _model = StateObject(
            wrappedValue: NativeProfileSwitcherViewModel(controller: controller)
        )
        self.title = title
        self.addProfileTitle = addProfileTitle
        self.onManageProfiles = onManageProfiles
    }

    var body: some View {
        presentedContent
            .onAppear(perform: model.startObserving)
            .onDisappear(perform: model.stopObserving)
    }

    private var presentedContent: some View {
        profileSwitcherContent
    }

    private var profileSwitcherContent: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(title)
                .font(.headline)

            if model.isLoaded {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(alignment: .top, spacing: 14) {
                        ForEach(model.profiles) { profile in
                            Button {
                                model.choose(profile, onComplete: dismiss.callAsFunction)
                            } label: {
                                VStack(spacing: 6) {
                                    NativeProfileAvatarView(profile: profile)
                                        .frame(width: 52, height: 52)
                                        .overlay(alignment: .bottomTrailing) {
                                            if profile.pinEnabled {
                                                Image(systemName: "lock.fill")
                                                    .font(.system(size: 9, weight: .bold))
                                                    .foregroundStyle(.white)
                                                    .frame(width: 18, height: 18)
                                                    .background(.black.opacity(0.72), in: Circle())
                                            }
                                        }

                                    Text(profile.name)
                                        .font(.caption)
                                        .lineLimit(1)
                                        .frame(width: 64)
                                }
                            }
                            .buttonStyle(.plain)
                            .disabled(model.isSubmitting)
                        }

                        if model.canAddProfile {
                            Button {
                                onManageProfiles()
                            } label: {
                                VStack(spacing: 6) {
                                    Image(systemName: "plus")
                                        .font(.system(size: 19, weight: .semibold))
                                        .frame(width: 52, height: 52)
                                        .background(.secondary.opacity(0.12), in: Circle())
                                    Text(addProfileTitle)
                                        .font(.caption)
                                        .multilineTextAlignment(.center)
                                        .frame(width: 64)
                                }
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            } else {
                ProgressView()
                    .frame(maxWidth: .infinity)
            }

            if let lockedProfile = model.lockedProfile {
                Divider()
                Text("Enter PIN for \(lockedProfile.name)")
                    .font(.subheadline.weight(.semibold))

                SecureField("4-digit PIN", text: Binding(
                    get: { model.pin },
                    set: model.updatePin
                ))
                .keyboardType(.numberPad)
                .textContentType(.password)
                .multilineTextAlignment(.center)
                .font(.title3.monospacedDigit())
                .padding(.horizontal, 12)
                .frame(height: 42)
                .background(.secondary.opacity(0.1), in: RoundedRectangle(cornerRadius: 12))

                if let errorMessage = model.errorMessage {
                    Text(errorMessage)
                        .font(.caption)
                        .foregroundStyle(.red)
                        .fixedSize(horizontal: false, vertical: true)
                }

                HStack {
                    Button("Cancel", action: model.cancelUnlock)
                    Spacer()
                    Button("Unlock") {
                        model.unlock(onComplete: dismiss.callAsFunction)
                    }
                    .disabled(model.pin.count != 4 || model.isSubmitting)
                }
            }
        }
        .padding(18)
        .frame(minWidth: 250, idealWidth: 330, maxWidth: 360)
    }
}

/// One main page of the phone, built when it is first opened.
@available(iOS 16.0, *)
private struct PhonePage: View {
    let tab: NuvioAppTab
    @ObservedObject var appCoordinator: AppNavigationCoordinator
    @ObservedObject var menuStore: PhoneMenuStore

    var body: some View {
        TabContentView(
            tab: tab,
            usesNativeTabBar: true,
            usesTabletFloatingTabBar: false,
            coordinator: appCoordinator.coordinator(for: tab),
            appCoordinator: appCoordinator
        )
        .tint(Color(uiColor: menuStore.accentColor))
    }
}

/// Keeps the main pages that were opened and shows one of them, as a tab bar controller does: the others stay
/// children but leave the view tree, so Compose stops them. A TabView is no choice here: UIKit moves every page after
/// the fifth under its own "More" list, also when its bar is hidden.
@available(iOS 16.0, *)
private struct PhonePagesView: UIViewControllerRepresentable {
    let selectedTab: NuvioAppTab
    let menuTabs: [NuvioAppTab]
    let appCoordinator: AppNavigationCoordinator
    let menuStore: PhoneMenuStore

    func makeUIViewController(context: Context) -> PhonePagesController {
        PhonePagesController()
    }

    func updateUIViewController(_ controller: PhonePagesController, context: Context) {
        // Settings starts anew each time, as before.
        controller.show(selectedTab, keeping: menuTabs) { tab in
            let page = UIHostingController(
                rootView: PhonePage(tab: tab, appCoordinator: appCoordinator, menuStore: menuStore)
            )
            page.view.backgroundColor = nuvioBackgroundColor
            return page
        }
    }
}

@available(iOS 16.0, *)
private final class PhonePagesController: UIViewController {
    private var pages: [NuvioAppTab: UIViewController] = [:]

    func show(_ tab: NuvioAppTab, keeping kept: [NuvioAppTab], makePage: (NuvioAppTab) -> UIViewController) {
        for (other, page) in pages where other != tab {
            page.viewIfLoaded?.removeFromSuperview()
            guard !kept.contains(other) else { continue }
            pages[other] = nil
            // Ending a page can publish changes, which SwiftUI doesn't allow while it updates its views.
            DispatchQueue.main.async {
                page.willMove(toParent: nil)
                page.removeFromParent()
            }
        }

        if let page = pages[tab] {
            guard page.view.superview == nil else { return }
            attach(page)
        } else {
            let page = makePage(tab)
            pages[tab] = page
            addChild(page)
            attach(page)
            page.didMove(toParent: self)
        }
    }

    private func attach(_ page: UIViewController) {
        page.view.frame = view.bounds
        page.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        view.addSubview(page.view)
    }
}

/// Shows its content while the main page itself is on screen, not a page opened from it.
@available(iOS 16.0, *)
private struct MainPageOnly<Content: View>: View {
    @ObservedObject var coordinator: TabNavigationCoordinator
    @ViewBuilder let content: () -> Content

    var body: some View {
        if coordinator.path.isEmpty {
            ZStack { content() }
        }
    }
}

/// The phone's bottom menu. PhoneMenuBar.kt decides when it is small and knows its height for the pages' lists.
@available(iOS 16.0, *)
private struct PhoneMenuBar: View {
    /// Narrower than this a page's name is hard to read; more pages than fit slide sideways.
    private static let minimumItemWidth: CGFloat = 64

    let tabs: [NuvioAppTab]
    let showsSearch: Bool
    let selected: NuvioAppTab
    let isSmall: Bool
    let accentColor: Color
    let title: (NuvioAppTab) -> String
    let onSelect: (NuvioAppTab) -> Void
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        HStack(spacing: 10) {
            if isSmall {
                roundButton(
                    selected,
                    label: NativeTabBridgeKt.nativeMenuBarSmallLabel(title: title(selected)),
                    isSelected: false
                ) {
                    NativeTabBridgeKt.nativeMenuBarShowWhole()
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            } else {
                wholeBar
                    .frame(maxWidth: 480)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            if showsSearch {
                roundButton(.search, label: title(.search), isSelected: selected == .search) {
                    onSelect(.search)
                }
            }
        }
        .padding(.horizontal, isSmall ? 20 : 16)
        .padding(.bottom, isSmall ? 26 : 22)
        .animation(reduceMotion ? nil : .easeInOut(duration: 0.22), value: isSmall)
    }

    private var wholeBar: some View {
        GeometryReader { space in
            let width = max(Self.minimumItemWidth, space.size.width / CGFloat(max(tabs.count, 1)))
            ScrollViewReader { reader in
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 0) {
                        ForEach(tabs, id: \.self) { tab in
                            item(tab)
                                .frame(width: width, height: space.size.height)
                        }
                    }
                }
                .scrollDisabled(width * CGFloat(tabs.count) <= space.size.width + 1)
                .onAppear { reader.scrollTo(selected) }
                .onChange(of: selected) { tab in reader.scrollTo(tab) }
            }
        }
        .padding(4)
        .frame(height: 62)
        .background(.ultraThinMaterial, in: Capsule())
        .clipShape(Capsule())
        .overlay {
            Capsule()
                .stroke(Color.white.opacity(0.18), lineWidth: 0.8)
                .allowsHitTesting(false)
        }
    }

    private func item(_ tab: NuvioAppTab) -> some View {
        Button {
            onSelect(tab)
        } label: {
            VStack(spacing: 3) {
                icon(tab, size: 22)
                // A fixed size, as in iOS's own tab bar: with larger text, holding a page shows it large.
                Text(title(tab))
                    .font(.system(size: 11, weight: .semibold))
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
            }
            .padding(.horizontal, 4)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .foregroundStyle(tint(isSelected: tab == selected))
            .background(Color.white.opacity(tab == selected ? 0.18 : 0), in: Capsule())
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(title(tab))
        .accessibilityAddTraits(tab == selected ? .isSelected : [])
        .accessibilityShowsLargeContentViewer {
            icon(tab, size: 22)
            Text(title(tab))
        }
    }

    private func roundButton(
        _ tab: NuvioAppTab,
        label: String,
        isSelected: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            icon(tab, size: 25)
                .foregroundStyle(tint(isSelected: isSelected))
                .frame(width: isSmall ? 56 : 62, height: isSmall ? 56 : 62)
                .background(.ultraThinMaterial, in: Circle())
                .overlay {
                    Circle().stroke(Color.white.opacity(0.18), lineWidth: 0.8)
                }
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
        .accessibilityAddTraits(isSelected ? .isSelected : [])
        .accessibilityShowsLargeContentViewer {
            icon(tab, size: 25)
            Text(title(tab))
        }
    }

    private func icon(_ tab: NuvioAppTab, size: CGFloat) -> some View {
        Image(uiImage: tab == .profile
            ? (UIImage(systemName: "gearshape") ?? UIImage())
            : NuvioNativeTabIcon.image(for: tab))
            .renderingMode(.template)
            .resizable()
            .scaledToFit()
            .frame(width: size, height: size)
    }

    private func tint(isSelected: Bool) -> Color {
        isSelected ? accentColor : Color.white.opacity(0.92)
    }
}

@available(iOS 16.0, *)
struct NativeNavContentView: View {
    @StateObject private var appCoordinator = AppNavigationCoordinator()
    @ObservedObject private var systemUI = SystemUI.shared
    @StateObject private var menuStore = PhoneMenuStore()
    @State private var suppressProfileTabSelection = false

    private var usesNativeTabBar: Bool {
        UIDevice.current.userInterfaceIdiom == .phone
    }

    private var usesTabletFloatingTabBar: Bool {
        UIDevice.current.userInterfaceIdiom == .pad
    }

    private var phonePages: some View {
        ZStack {
            PhonePagesView(
                selectedTab: appCoordinator.selectedTab,
                menuTabs: appCoordinator.visibleTabs.filter { $0 != .profile },
                appCoordinator: appCoordinator,
                menuStore: menuStore
            )
            .ignoresSafeArea()

            if appCoordinator.isAppReady && appCoordinator.isMainContentVisible {
                MainPageOnly(coordinator: appCoordinator.coordinator(for: appCoordinator.selectedTab)) {
                    PhoneMenuBar(
                        tabs: appCoordinator.visibleTabs.filter { $0 != .profile && $0 != .search },
                        showsSearch: appCoordinator.visibleTabs.contains(.search),
                        selected: appCoordinator.selectedTab,
                        isSmall: menuStore.isMenuSmall,
                        accentColor: Color(uiColor: menuStore.accentColor),
                        title: { tab in
                            tab == .profile ? NativeTabBridgeKt.nativeSettingsTitle() : appCoordinator.title(for: tab)
                        },
                        onSelect: { tab in appCoordinator.activateTab(named: tab.rawValue) }
                    )
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
                    // Measured from the edge of the screen, and it stays there behind the keyboard.
                    .ignoresSafeArea(edges: .bottom)

                    settingsControl
                        // Level with the trailer's speaker button that Home draws at the left.
                        .padding(.top, 6)
                        .padding(.trailing, 16)
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing)
                }
                .zIndex(2)
            }
        }
        .onAppear { NativeTabBridgeKt.nativeMenuBarShowWhole() }
        .onChange(of: appCoordinator.selectedTab) { _ in NativeTabBridgeKt.nativeMenuBarShowWhole() }
    }

    /// Settings; holding it opens the profile switcher.
    private var settingsControl: some View {
        Button {
            if suppressProfileTabSelection {
                suppressProfileTabSelection = false
                return
            }
            appCoordinator.selectTab(.profile)
            NativeTabBridgeKt.nativeTabSelect(tabName: NuvioAppTab.profile.rawValue)
        } label: {
            Image(systemName: "gearshape")
            .font(.system(size: 20, weight: .medium))
            .foregroundStyle(.white)
            .frame(width: 44, height: 44)
            .background(.ultraThinMaterial, in: Circle())
            .overlay {
                Circle().stroke(Color.white.opacity(0.18), lineWidth: 0.8)
            }
            .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(NativeTabBridgeKt.nativeSettingsTitle())
        .accessibilityAddTraits(appCoordinator.selectedTab == .profile ? .isSelected : [])
        .accessibilityAction(named: Text(appCoordinator.localizedSwitchProfileTitle)) {
            guard appCoordinator.isAppReady else { return }
            appCoordinator.isProfileSwitcherPresented = true
        }
        .simultaneousGesture(
            LongPressGesture(minimumDuration: 0.45)
                .onEnded { _ in
                    guard appCoordinator.isAppReady else { return }
                    suppressProfileTabSelection = true
                    UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                    appCoordinator.isProfileSwitcherPresented = true
                }
        )
        .sheet(isPresented: $appCoordinator.isProfileSwitcherPresented) {
            NativeProfileSwitcherView(
                controller: appCoordinator.profileSwitcherController,
                title: appCoordinator.localizedSwitchProfileTitle,
                addProfileTitle: appCoordinator.localizedAddProfileTitle,
                onManageProfiles: appCoordinator.openProfileManagement
            )
            .presentationDetents([.medium, .large])
            .presentationDragIndicator(.visible)
        }
    }

    private var tabContentHost: some View {
        ZStack {
            ForEach(appCoordinator.visibleTabs, id: \.self) { tab in
                TabContentView(
                    tab: tab,
                    usesNativeTabBar: usesNativeTabBar,
                    usesTabletFloatingTabBar: usesTabletFloatingTabBar,
                    coordinator: appCoordinator.coordinator(for: tab),
                    appCoordinator: appCoordinator
                )
                .opacity(appCoordinator.selectedTab == tab ? 1 : 0)
                .allowsHitTesting(appCoordinator.selectedTab == tab)
                .accessibilityHidden(appCoordinator.selectedTab != tab)
                .zIndex(appCoordinator.selectedTab == tab ? 1 : 0)
            }
        }
    }

    @ViewBuilder
    var body: some View {
        ZStack {
            Group {
                if appCoordinator.isMainContentMounted {
                    if usesNativeTabBar {
                        phonePages
                    } else if appCoordinator.usesSingleTabletRoot {
                        // Keep a single root identity. Compose owns tab state and
                        // SwiftUI binds the selected tab's saved navigation path.
                        TabContentView(
                            tab: appCoordinator.selectedTab,
                            usesNativeTabBar: false,
                            usesTabletFloatingTabBar: true,
                            coordinator: appCoordinator.coordinator(for: appCoordinator.selectedTab),
                            appCoordinator: appCoordinator
                        )
                    } else {
                        tabContentHost
                    }
                } else {
                    Color(uiColor: nuvioBackgroundColor)
                        .ignoresSafeArea(.all)
                }
            }
            // The normal app covers the persistent player during manual PiP,
            // including its transparent bars and safe-area margins.
            .background(Color(uiColor: nuvioBackgroundColor).ignoresSafeArea(.all))
            .zIndex(0)

            if let player = appCoordinator.hostedPlayer {
                HostedPlayerView(player: player, appCoordinator: appCoordinator)
                    .id(player.wrapper.id)
                    // AVKit owns the floating PiP window. Keep the original
                    // controller and source layer attached, at normal opacity.
                    // Move the player behind navigation instead of fading its
                    // entire rendering hierarchy or replacing the host.
                    .allowsHitTesting(!systemUI.isPlayerMinimized)
                    .accessibilityHidden(systemUI.isPlayerMinimized)
                    .verticalBarDisabled(!systemUI.isPlayerMinimized)
                    .zIndex(systemUI.isPlayerMinimized ? -1 : 1)
            }

            AppGateComposeView(appCoordinator: appCoordinator)
                .ignoresSafeArea(.all)
                .allowsHitTesting(!appCoordinator.isAppReady)
                .accessibilityHidden(appCoordinator.isAppReady)
                .zIndex(2)
        }
        .onReceive(NotificationCenter.default.publisher(for: manualPictureInPictureClosedNotification)) { notification in
            guard let owner = notification.object as? UIViewController,
                  systemUI.activePlayer === owner else { return }
            appCoordinator.closeHostedPlayer()
        }
        .animation(.easeInOut(duration: 0.18), value: appCoordinator.selectedTab)
        .onChange(of: appCoordinator.isProfileSwitcherPresented) { isPresented in
            if !isPresented {
                suppressProfileTabSelection = false
            }
        }
    }
}

@available(iOS 16.0, *)
private struct HostedPlayerView: View {
    let player: AppNavigationCoordinator.HostedPlayer
    let appCoordinator: AppNavigationCoordinator
    @StateObject private var libraryToolbar = LibraryToolbarModel()

    var body: some View {
        FullWidthComposeHost(verticalEdges: [.top, .bottom]) { sideInsets in
            DetailComposeView(
                route: player.wrapper.route,
                coordinator: player.origin,
                appCoordinator: appCoordinator,
                sideInsets: sideInsets,
                libraryToolbarItem: libraryToolbar.item,
                hostedPlayerID: player.wrapper.id
            )
        }
    }
}

struct ContentView: View {
    @Environment(\.scenePhase) private var scenePhase
    @ObservedObject private var systemUI = SystemUI.shared

    var body: some View {
        Group {
            if #available(iOS 16.0, *) {
                NativeNavContentView()
                    .accessibilityHidden(systemUI.pictureInPictureMessage != nil)
                    .allowsHitTesting(systemUI.pictureInPictureMessage == nil)
            } else {
                ComposeView()
                    .ignoresSafeArea(.all)
                    .accessibilityHidden(systemUI.pictureInPictureMessage != nil)
                    .allowsHitTesting(systemUI.pictureInPictureMessage == nil)
            }
        }
        .persistentSystemOverlays(systemUI.isPlayerImmersive ? .hidden : .automatic)
        .statusBarHidden(systemUI.isPlayerImmersive)
        .overlay {
            if let message = systemUI.pictureInPictureMessage {
                Color.black
                    .ignoresSafeArea()
                    .overlay {
                        VStack(spacing: 16) {
                            Image(uiImage: AVPictureInPictureController.pictureInPictureButtonStartImage)
                                .renderingMode(.template)
                                .resizable()
                                .scaledToFit()
                                .frame(width: 96, height: 72)
                                .accessibilityHidden(true)
                            Text(message)
                                .font(.body)
                                .multilineTextAlignment(.center)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        .foregroundStyle(.gray)
                        .padding(24)
                        .accessibilityElement(children: .combine)
                    }
            }
        }
        .onChange(of: scenePhase) { phase in
            if phase == .active {
                DispatchQueue.main.async {
                    NotificationCenter.default.post(name: playerSceneDidActivateNotification, object: nil)
                }
            }
        }
    }
}

private extension UIColor {
    convenience init?(hexString: String?) {
        guard var value = hexString?.trimmingCharacters(in: .whitespacesAndNewlines),
              !value.isEmpty else {
            return nil
        }
        if value.hasPrefix("#") {
            value.removeFirst()
        }
        guard value.count == 6, let rgb = UInt64(value, radix: 16) else {
            return nil
        }
        self.init(
            red: CGFloat((rgb >> 16) & 0xFF) / 255,
            green: CGFloat((rgb >> 8) & 0xFF) / 255,
            blue: CGFloat(rgb & 0xFF) / 255,
            alpha: 1
        )
    }
}
