package com.ujsbox.shared

import com.ujsbox.core.ble.*
import com.ujsbox.core.common.*
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import com.ujsbox.feature.academic.*
import com.ujsbox.feature.portal.*
import com.ujsbox.feature.pangguai.*
import com.ujsbox.feature.quzhi.*
import com.ujsbox.feature.bus.*
import kotlinx.coroutines.*

class PlatformDependencies(
    val cache: NamespacedCacheStore,
    val secureStorage: SecureStorage,
    val networkSignalProvider: PlatformNetworkSignalProvider,
    val bleClient: BleClient,
    val waterGateway: WaterGateway
) {
    /** Scaffold bootstrap for both native shells. Real credentials require a platform adapter. */
    constructor(database: DatabaseDriverFactory, network: NetworkPlatformContext) : this(
        NamespacedCacheStore(database.createDriver()), UnconfiguredSecureStorage,
        createNetworkSignalProvider(network), StubBleClient(BleState.Unsupported), OfflineWaterGateway
    )
}
class AppContainer(platformDependencies: PlatformDependencies) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    internal val clients = NetworkNamespace.entries.associateWith(HttpClientFactory()::createClient)
    val remoteConfigDataSource: RemoteConfigDataSource = PublicConfigDataSource(clients.getValue(NetworkNamespace.REMOTE_CONFIG))
    val remoteConfigStore = RemoteConfigStore()
    private val academic = AcademicModuleEntry(remoteConfigStore)
    private val portal = PortalModuleEntry(remoteConfigStore)
    private val laundry = PangguaiModuleEntry(remoteConfigStore)
    private val water = QuzhiModuleEntry(remoteConfigStore)
    private val bus = BusModuleEntry(remoteConfigStore)
    val moduleEntries: List<CampusModuleEntry> = listOf(academic, portal, laundry, water, bus)
    private val waterController = WaterSessionController(platformDependencies.cache, water,
        platformDependencies.bleClient, platformDependencies.waterGateway, scope)
    fun makeAcademicViewModel(): AcademicViewModel = AcademicViewModel()
    fun makePortalViewModel(): PortalViewModel = PortalViewModel()
    fun makePangguaiViewModel(): PangguaiViewModel = PangguaiViewModel(laundry)
    fun makeQuzhiViewModel(): QuzhiViewModel = QuzhiViewModel(waterController, water)
    fun makeBusViewModel(): BusViewModel = BusViewModel(bus)
    fun httpClientIdentityMap(): Map<NetworkNamespace, Int> = clients.mapValues { it.value.client.hashCode() }
    // The container takes ownership of the cache. Let outstanding recovery finish canceling first.
    private val cache = platformDependencies.cache
    init { scope.coroutineContext.job.invokeOnCompletion { cache.close() } }
    fun close() {
        scope.cancel()
        clients.values.forEach { it.close() }
    }
}
