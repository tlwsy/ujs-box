package com.ujsbox.shared

import com.ujsbox.core.ble.*
import com.ujsbox.core.common.*
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import com.ujsbox.feature.academic.*
import com.ujsbox.feature.portal.*
import com.ujsbox.feature.card.*
import com.ujsbox.feature.mail.*
import com.ujsbox.feature.volunteer.*
import kotlinx.coroutines.flow.combine
import com.ujsbox.feature.pangguai.*
import com.ujsbox.feature.quzhi.*
import com.ujsbox.feature.bus.*
import com.ujsbox.feature.library.*
import com.ujsbox.feature.parcel.*
import com.ujsbox.feature.feedback.*
import com.ujsbox.schoolauth.*
import kotlinx.coroutines.*

class PlatformDependencies(
    val cache: NamespacedCacheStore,
    val secureStorage: SecureStorage,
    val networkSignalProvider: PlatformNetworkSignalProvider,
    val bleClient: BleClient,
    val waterGateway: WaterGateway?,
    val busEndpoint: BusRealtimeEndpointConfig? = null,
    val laundrySigner: QiekjRequestSigner? = null,
    val settlementPort: WaterSettlementPort? = null,
    val laundryOrderAuthority: WasherOrderAuthority? = null,
    val laundryPhoneBrand: String = "Android",
    val feedbackRelayEndpoint: FeedbackRelayEndpointConfig? = null,
    val remoteConfigEndpoint: RemoteConfigEndpointConfig? = null,
    val updateFeedUrl: String? = null,
) {
    constructor(cache: NamespacedCacheStore, secureStorage: SecureStorage, networkSignalProvider: PlatformNetworkSignalProvider,
        bleClient: BleClient, waterGateway: WaterGateway?, busEndpoint: BusRealtimeEndpointConfig?,
        laundrySigner: QiekjRequestSigner?, settlementPort: WaterSettlementPort?,
        laundryOrderAuthority: WasherOrderAuthority?, laundryPhoneBrand: String, feedbackRelayEndpoint: FeedbackRelayEndpointConfig?) :
        this(cache, secureStorage, networkSignalProvider, bleClient, waterGateway, busEndpoint, laundrySigner,
            settlementPort, laundryOrderAuthority, laundryPhoneBrand, feedbackRelayEndpoint, null, null)

    constructor(cache: NamespacedCacheStore, secureStorage: SecureStorage, networkSignalProvider: PlatformNetworkSignalProvider,
        bleClient: BleClient, waterGateway: WaterGateway?, busEndpoint: BusRealtimeEndpointConfig?,
        laundrySigner: QiekjRequestSigner?, settlementPort: WaterSettlementPort?,
        laundryOrderAuthority: WasherOrderAuthority?, laundryPhoneBrand: String) :
        this(cache, secureStorage, networkSignalProvider, bleClient, waterGateway, busEndpoint, laundrySigner,
            settlementPort, laundryOrderAuthority, laundryPhoneBrand, null)

    constructor(cache: NamespacedCacheStore, secureStorage: SecureStorage, networkSignalProvider: PlatformNetworkSignalProvider,
        bleClient: BleClient, waterGateway: WaterGateway?) : this(cache, secureStorage, networkSignalProvider, bleClient,
        waterGateway, null, null, null)

    /** Production bootstrap for both native shells. */
    constructor(database: DatabaseDriverFactory, network: NetworkPlatformContext) :
        this(database, network, null, null)

    constructor(database: DatabaseDriverFactory, network: NetworkPlatformContext,
        laundrySigner: QiekjRequestSigner?, laundryOrderAuthority: WasherOrderAuthority?,
        laundryPhoneBrand: String = "Android") :
        this(database, network, laundrySigner, laundryOrderAuthority, laundryPhoneBrand, null)

    constructor(database: DatabaseDriverFactory, network: NetworkPlatformContext,
        laundrySigner: QiekjRequestSigner?, laundryOrderAuthority: WasherOrderAuthority?,
        laundryPhoneBrand: String, feedbackRelayEndpoint: FeedbackRelayEndpointConfig?) :
        this(database, network, laundrySigner, laundryOrderAuthority, laundryPhoneBrand, feedbackRelayEndpoint, null, null)

    constructor(database: DatabaseDriverFactory, network: NetworkPlatformContext,
        laundrySigner: QiekjRequestSigner?, laundryOrderAuthority: WasherOrderAuthority?,
        laundryPhoneBrand: String, feedbackRelayEndpoint: FeedbackRelayEndpointConfig?,
        remoteConfigEndpoint: RemoteConfigEndpointConfig?, updateFeedUrl: String?) : this(
        NamespacedCacheStore(database.createDriver()), database.createSecureStorage(),
        createNetworkSignalProvider(network), createPlatformBleClient(network), null,
        laundrySigner = laundrySigner, laundryOrderAuthority = laundryOrderAuthority,
        laundryPhoneBrand = laundryPhoneBrand,
        feedbackRelayEndpoint = feedbackRelayEndpoint,
        remoteConfigEndpoint = remoteConfigEndpoint, updateFeedUrl = updateFeedUrl,
    )
}
internal expect fun createPlatformBleClient(network: NetworkPlatformContext): BleClient

class AppContainer(platformDependencies: PlatformDependencies) {
    val scanRouter: ScanRouter = defaultScanRouter()
    val diagnosticLogStore = DiagnosticLogStore()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val cache = platformDependencies.cache
    private val secureStorage = ContainerSecureStorage(platformDependencies.secureStorage)
    private val schoolCookies = SecureCookiesStorage(secureStorage, StorageNamespace.SCHOOL_AUTH,
        sharedCookieDomains = setOf("ujs.edu.cn"), persistSessionCookiesTtlMillis = 7L * 24 * 3600 * 1000L)
    private val factory = HttpClientFactory()
    private val schoolClient = factory.createClient(NetworkNamespace.SCHOOL_AUTH, schoolCookies)
    private val rewriter = WrdWebVpnUrlRewriter()
    private val campusHttp = CampusHttpExecutor(schoolClient,
        platformDependencies.networkSignalProvider, VpnConflictProbe(), rewriter, diagnosticLogStore)
    val campusAuthRepository: CampusAuthRepository = DefaultCampusAuthRepository(campusHttp, schoolCookies, secureStorage, diagnosticLogStore)
    private val featureCookies = mapOf(
        NetworkNamespace.ACADEMIC to CampusFeatureCookies(schoolCookies, StorageNamespace.ACADEMIC, campusAuthRepository),
        NetworkNamespace.PORTAL to CampusFeatureCookies(schoolCookies, StorageNamespace.PORTAL, campusAuthRepository),
        NetworkNamespace.CARD to CampusFeatureCookies(schoolCookies, StorageNamespace.CARD, campusAuthRepository),
        NetworkNamespace.VOLUNTEER to CampusFeatureCookies(schoolCookies, StorageNamespace.VOLUNTEER, campusAuthRepository),
        NetworkNamespace.MAIL to CampusFeatureCookies(schoolCookies, StorageNamespace.MAIL, campusAuthRepository),
    )
    private val parcelCookies = SecureCookiesStorage(secureStorage, StorageNamespace.PARCEL,
        key = "parcel_mtop_cookies", sharedCookieDomains = setOf("taobao.com", "cainiao.com"),
        persistSessionCookiesTtlMillis = 7L * 24 * 3600 * 1000L)
    internal val clients = NetworkNamespace.entries.associateWith { namespace ->
        if (namespace == NetworkNamespace.SCHOOL_AUTH) schoolClient else factory.createClient(namespace, when (namespace) {
            NetworkNamespace.ACADEMIC, NetworkNamespace.PORTAL,
            NetworkNamespace.MAIL, NetworkNamespace.VOLUNTEER, NetworkNamespace.CARD -> featureCookies.getValue(namespace)
            NetworkNamespace.PARCEL -> parcelCookies
            NetworkNamespace.PANGGUAI, NetworkNamespace.QUZHI, NetworkNamespace.BUS -> io.ktor.client.plugins.cookies.ConstantCookiesStorage()
            else -> null
        })
    }
    private val signals = platformDependencies.networkSignalProvider
    private fun featureSession(namespace: NetworkNamespace) = DefaultCampusSessionClient(
        CampusHttpExecutor(clients.getValue(namespace), signals, VpnConflictProbe(), rewriter,
            diagnostics = diagnosticLogStore.takeIf { namespace != NetworkNamespace.CARD && namespace != NetworkNamespace.VOLUNTEER }),
        featureCookies.getValue(namespace), campusAuthRepository, rewriter,
    )
    fun makeVolunteerViewModel() = VolunteerViewModel(featureSession(NetworkNamespace.VOLUNTEER), secureStorage)
    fun makeMailViewModel() = MailViewModel(featureSession(NetworkNamespace.MAIL), secureStorage)
    private val cardRepository = CardRepository(featureSession(NetworkNamespace.CARD), clients.getValue(NetworkNamespace.CARD),
        secureStorage, platformDependencies.cache, signals)
    fun makeCardViewModel() = CardViewModel(cardRepository)
    fun makeCampusHubViewModel() = CampusHubViewModel(cache)
    fun makeAppUxPreferencesViewModel() = AppUxPreferencesViewModel(cache)
    fun readAppUxPreferences(): AppUxPreferencesState = AppUxPreferencesStore.read(cache)
    /** Clears only disposable non-credential caches (bus catalog, remote config, diagnostic logs).
     *  Never touches credentials, user timetables, dashboard preferences, or unsettled water sessions. */
    fun clearNonEssentialCaches() {
        cache.clear(StorageNamespace.BUS)
        cache.transaction {
            val ns = StorageNamespace.REMOTE_CONFIG
            val settings = listOf("updates.ignored", "updates.checked", "updates.release").associateWith { cache.read(ns, it) }
            cache.clear(ns)
            settings.forEach { (key, value) -> if (value != null) cache.write(ns, key, value) }
        }
        diagnosticLogStore.clear()
    }
    val campusSessionClient: CampusSessionClient = featureSession(NetworkNamespace.ACADEMIC)
    private val academicRepository = DefaultAcademicRepository(campusSessionClient, platformDependencies.cache, diagnostics = diagnosticLogStore)
    val gradeReleaseMonitor = GradeReleaseMonitor(academicRepository, scope)
    private val classroomRepository = DefaultEmptyClassroomRepository(
        campusSessionClient, academicRepository, platformDependencies.cache, diagnostics = diagnosticLogStore,
    )
    private val portalRepository = DefaultPortalRepository(featureSession(NetworkNamespace.PORTAL), platformDependencies.cache,
        diagnostics = diagnosticLogStore)
    fun makeCampusAuthViewModel(): CampusAuthViewModel = CampusAuthViewModel(campusAuthRepository)
    val remoteConfigDataSource: RemoteConfigDataSource = PublicConfigDataSource(clients.getValue(NetworkNamespace.REMOTE_CONFIG))
    val remoteConfigStore = RemoteConfigStore()
    private val remoteSync = RemoteConfigSyncCoordinator(cache, remoteConfigStore, remoteConfigDataSource,
        platformDependencies.remoteConfigEndpoint ?: RemoteConfigEndpointConfig(null))
    suspend fun refreshRemoteConfig() = withContext(Dispatchers.Main.immediate) { remoteSync.refresh() }
    fun triggerRemoteConfigRefresh() { scope.launch { refreshRemoteConfig() } }

    val appUpdateViewModel = AppUpdateViewModel(cache,
        AppReleaseFeed(remoteConfigDataSource, platformDependencies.updateFeedUrl), scope)
    private val academic = AcademicModuleEntry(remoteConfigStore)
    private val portal = PortalModuleEntry(remoteConfigStore)
    private val laundry = PangguaiModuleEntry(remoteConfigStore)
    private val water = QuzhiModuleEntry(remoteConfigStore)
    private val bath = BathModuleEntry(remoteConfigStore)
    private val bus = BusModuleEntry(remoteConfigStore)
    private val library = LibraryModuleEntry(remoteConfigStore)
    private val parcel = ParcelModuleEntry(remoteConfigStore)
    private val feedback = FeedbackModuleEntry(remoteConfigStore)
    val feedbackReplyMonitor = FeedbackReplyMonitor(feedback, platformDependencies.cache, secureStorage,
        clients.getValue(NetworkNamespace.FEEDBACK), platformDependencies.feedbackRelayEndpoint ?: FeedbackRelayEndpointConfig(null),
        scope, diagnostics = diagnosticLogStore)
    fun makeFeedbackViewModel() = FeedbackViewModel(feedbackReplyMonitor)
    private val parcelRepository = ParcelRepository(platformDependencies.cache)
    private val parcelNativeGateway: ParcelNativeGateway = DefaultParcelMtopClient(clients.getValue(NetworkNamespace.PARCEL), parcelCookies)
    private fun campusEntry(module: ModuleId): CampusModuleEntry = object : CampusModuleEntry {
        override val id = module
        override val availability = remoteConfigStore.availabilityFor(module)
    }
    val moduleEntries: List<CampusModuleEntry> = listOf(
        academic, portal, laundry, water, bath, bus, library, parcel, feedback,
        campusEntry(ModuleId.VOLUNTEER), campusEntry(ModuleId.MAIL), campusEntry(ModuleId.CARD),
    )
    private val quzhiCloud = QzxyCloudClient(clients.getValue(NetworkNamespace.QUZHI))
    private val quzhiAccounts = QuzhiAccountRepository(quzhiCloud, secureStorage, platformDependencies.cache)
    private val bathRepository = BathRepository(clients.getValue(NetworkNamespace.QUZHI_LOGISTICS),
        secureStorage, platformDependencies.cache, quzhiCloud, quzhiAccounts)
    private val gateway = platformDependencies.waterGateway ?: QuzhiWaterGateway(quzhiCloud, quzhiAccounts, platformDependencies.cache,
        platformDependencies.settlementPort?.let { WaterSettlementOutbox(platformDependencies.cache, it) }, diagnosticLogStore)
    private val laundryRepository = PangguaiRepository(QiekjApiClient(clients.getValue(NetworkNamespace.PANGGUAI),
        platformDependencies.laundrySigner, platformDependencies.laundryOrderAuthority,
        platformDependencies.laundryPhoneBrand, diagnostics = diagnosticLogStore),
        secureStorage, platformDependencies.cache)
    private val busRepository = DefaultBusRepository(clients.getValue(NetworkNamespace.BUS), platformDependencies.cache, platformDependencies.busEndpoint, diagnosticLogStore)
    // Intentionally hidden from UI until a convenient sign-in flow is available; initialize lazily to avoid startup overhead.
    // LIBRARY uses the factory's stateless cookie jar and no-redirect, no-replay engine directly.
    private val libraryRepository by lazy {
        LibraryRepository(
            clients.getValue(NetworkNamespace.LIBRARY), secureStorage, cache, diagnosticLogStore,
        )
    }
    private val waterController = WaterSessionController(platformDependencies.cache, water,
        platformDependencies.bleClient, gateway, scope, quzhiAccounts, diagnosticLogStore)
    val accountManagement = AppAccountManagementCoordinator(
        waterController, campusAuthRepository, cardRepository, bathRepository, laundryRepository,
        parcelRepository, parcelNativeGateway, featureCookies.values.toList(), cache, secureStorage,
        remoteSync, appUpdateViewModel, feedbackReplyMonitor, diagnosticLogStore, scope,
    )
    fun hasUnsettledWaterSession(): Boolean = accountManagement.hasUnsettledWaterSession()
    suspend fun wipeAllLocalData(): AppDataWipeResult = accountManagement.wipeAllLocalData()

    fun makeAcademicViewModel(): AcademicViewModel = AcademicViewModel(academicRepository, gradeReleaseMonitor)
    fun makeEmptyClassroomViewModel(): EmptyClassroomViewModel = EmptyClassroomViewModel(classroomRepository)
    fun makePortalViewModel(): PortalViewModel = PortalViewModel(portalRepository)
    fun makePangguaiViewModel(): PangguaiViewModel = PangguaiViewModel(laundry, laundryRepository)
    fun makeQuzhiViewModel(): QuzhiViewModel = QuzhiViewModel(waterController, water)
    fun makeBathViewModel(): BathViewModel = BathViewModel(bath, bathRepository)
    fun makeBusViewModel(): BusViewModel = BusViewModel(bus, busRepository)
    /** Intentionally unexposed in UI until sign-in UX is ready; retained for smoke tests and future re-enable. */
    fun makeLibraryViewModel(): LibraryViewModel = LibraryViewModel(library, libraryRepository)
    fun makeParcelViewModel(): ParcelViewModel = ParcelViewModel(parcel, parcelRepository, parcelNativeGateway)
    suspend fun fetchBusLiveActivitySnapshot(lineId: String, boardingStop: String? = null): BusLiveActivitySnapshot =
        busRepository.fetchLiveActivitySnapshot(lineId, boardingStop)
    fun httpClientIdentityMap(): Map<NetworkNamespace, Int> = clients.mapValues { it.value.client.hashCode() }
    // The container takes ownership of the cache. Let outstanding recovery finish canceling first.
    init {
        scope.coroutineContext.job.invokeOnCompletion { cache.close() }
        scope.launch { cardRepository.monitorSession() }
        scope.launch {
            combine(campusAuthRepository.state, campusAuthRepository.networkMode) { auth, mode -> auth to mode }
                .collect { (auth, _) ->
                    if (auth != CampusAuthSessionState.Authenticated) featureCookies.values.forEach { it.invalidate() }
                }
        }
    }
    fun close() {
        scope.cancel()
        clients.values.forEach { it.close() }
    }
}
