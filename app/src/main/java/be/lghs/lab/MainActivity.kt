package be.lghs.lab

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import be.lghs.lab.data.DeliverooRepository
import be.lghs.lab.data.DoorAlarm
import be.lghs.lab.data.MpdClient
import be.lghs.lab.data.NukiRepository
import be.lghs.lab.data.DoorStatus
import be.lghs.lab.data.NukiWebRepository
import be.lghs.lab.data.WelcomeDetector
import be.lghs.lab.data.doorActivity
import be.lghs.lab.data.RendererClient
import be.lghs.lab.data.TecRepository
import be.lghs.lab.data.TransportConfigRepository
import be.lghs.lab.data.TrainBoard
import be.lghs.lab.data.TrainCache
import be.lghs.lab.data.TrainRepository
import be.lghs.lab.data.TrainRoute
import be.lghs.lab.data.TransportConfig
import be.lghs.lab.data.SpaceApiRepository
import be.lghs.lab.data.WeatherRepository
import be.lghs.lab.databinding.ActivityMainBinding
import be.lghs.lab.ui.Chime
import be.lghs.lab.ui.InfoPanel
import be.lghs.lab.ui.MusicPanel
import be.lghs.lab.ui.TransportPanel
import be.lghs.lab.ui.WelcomeOverlay
import be.lghs.lab.update.Updater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var info: InfoPanel
    private lateinit var music: MusicPanel
    private lateinit var transport: TransportPanel
    private val tec = TecRepository()
    private lateinit var transportConfig: TransportConfigRepository
    private lateinit var trainCache: TrainCache
    private lateinit var chime: Chime
    private lateinit var welcome: WelcomeOverlay

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        hideSystemBars()
        // Version déployée : tag de la release (v0.4.0), -dev pour un build local
        binding.appVersion.text = "v${BuildConfig.VERSION_NAME}" + if (BuildConfig.DEBUG) " debug" else ""
        chime = Chime(this)
        info = InfoPanel(binding.panelInfo, onCourierNear = { chime.play(R.raw.deliveroo) })
        music = MusicPanel(binding.panelInfo.music, lifecycleScope)
        transport = TransportPanel(binding.panelTransport, lifecycleScope)
        trainCache = TrainCache(java.io.File(filesDir, "trains.json"))
        transport.restoreTrains(trainCache.load(), nowSec())
        transportConfig = TransportConfigRepository(this)
        welcome = WelcomeOverlay(binding.welcome, binding.welcomeParticles, binding.welcomeTitle, binding.welcomeLine, binding.welcomeName)

        // Tout ne tourne que quand l'app est visible
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                // Cache local ou fichiers embarqués, puis version GitHub toutes les heures.
                // Seuls bus et trains attendent cette config : le reste démarre tout de suite.
                launch {
                    transportConfig.load()
                    // Preview : garde le dashboard/ embarqué (celui de la branche), pas celui de main
                    if (BuildConfig.APPLICATION_ID.endsWith(".preview")) return@launch
                    poll("config transports", everyMs = Config.REMOTE_CONFIG_REFRESH_MS, retryMs = 5 * 60_000) {
                        transportConfig.refresh()
                    }
                }
                launch {
                    // Un renderer actif (Spotify, AirPlay…) prime sur MPD
                    combine(MpdClient.nowPlaying(), RendererClient.nowPlaying().onStart { emit(null) }) { mpd, renderer ->
                        renderer ?: mpd
                    }.collect { music.show(it) }
                }
                launch {
                    var n = 0L
                    while (true) {
                        val now = System.currentTimeMillis()
                        info.showClock(now)
                        info.renderDelivery(now / 1000)
                        music.tick()
                        if (n++ % 10 == 0L) transport.render(now / 1000)
                        delay(1_000 - now % 1_000)
                    }
                }
                // Le bridge rate parfois une lecture Bluetooth : on garde le dernier état connu
                // et on n'affiche « Nuki ? » qu'après 3 échecs d'affilée (15 s)
                var nukiFailures = 0
                var lastDoor: DoorStatus? = null
                var welcomeJob: Job? = null
                val welcomeDetector = WelcomeDetector(startedAtSec = nowSec())
                val doorAlarm = DoorAlarm(afterSec = Config.DOOR_ALERT_AFTER_SEC)
                poll("Nuki", everyMs = 5_000, onError = { if (++nukiFailures >= 3) binding.tilePorte.showDoor(null) }) {
                    val door = NukiRepository.fetch()
                    binding.tilePorte.showDoor(door)
                    nukiFailures = 0
                    if (doorAlarm.update(door, nowSec())) chime.play(R.raw.porte)
                    // La porte bouge : le journal Nuki Web dira qui (le bridge ne le dit pas)
                    if (doorActivity(lastDoor, door)) {
                        welcomeJob?.cancel()
                        welcomeJob = launch { lookForWelcome(welcomeDetector) }
                    }
                    lastDoor = door
                }
                poll("Deliveroo", everyMs = 15_000) {
                    info.showDelivery(DeliverooRepository.fetch(), nowSec())
                }
                poll("météo", everyMs = 10 * 60_000, retryMs = 60_000) {
                    info.showWeather(WeatherRepository.fetch())
                }
                poll("SpaceAPI", everyMs = 60_000) {
                    info.showSpace(SpaceApiRepository.fetch())
                }
                poll("TEC", everyMs = 30_000, onError = { transport.showBusError("TEC indisponible", nowSec()) }) {
                    val board = tec.fetch(transportConfig.awaitConfig())
                    transport.showBuses(board.departures, nowSec(), if (board.realtime) null else "TEC temps réel indisponible : tram à l'heure prévue")
                }
                // Un trajet à la fois : un 504 iRail sur l'un n'empêche pas la mise à jour des autres
                poll("SNCB", everyMs = 60_000) {
                    val config = transportConfig.awaitConfig()
                    val boards = config.trainRoutes.associateWith { fetchTrains(it, config) }
                    transport.showTrains(boards, nowSec())
                    trainCache.save(transport.savedTrains)
                }
                // Nouvelle release GitHub : une minute après le démarrage, puis toutes les 5 min
                launch {
                    delay(60_000)
                    poll("mise à jour", everyMs = Config.UPDATE_CHECK_MS) {
                        Updater.checkAndInstall(this@MainActivity)
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // À chaque retour au premier plan : un fichier poussé par adb est pris en compte sans réinstallation
        Secrets.load(this)
        binding.tilePorte.start(Config.cameraPorte)
        binding.tileSas.start(Config.cameraSas)
    }

    // Libère les décodeurs matériels quand l'app n'est plus visible
    override fun onStop() {
        binding.tilePorte.release()
        binding.tileSas.release()
        chime.release()
        super.onStop()
    }

    // En launcher, « retour » ne doit pas quitter l'écran d'accueil
    @Deprecated("Remplacé par OnBackPressedDispatcher, mais suffit ici")
    @Suppress("MissingSuperCall")
    override fun onBackPressed() = Unit

    /** Sortie de secours vers les réglages Android : touche Menu/Réglages, ou appui long sur OK. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SETTINGS -> openSettings()
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> event.startTracking()
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    override fun onKeyLongPress(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
            openSettings()
            return true
        }
        return super.onKeyLongPress(keyCode, event)
    }

    private fun openSettings() {
        startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun kotlinx.coroutines.CoroutineScope.poll(
        name: String,
        everyMs: Long,
        retryMs: Long = everyMs,
        onError: () -> Unit = {},
        block: suspend () -> Unit,
    ) = launch {
        while (true) {
            val wait = try {
                block()
                everyMs
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Dashboard", "$name: ${e.message}")
                onError()
                retryMs
            }
            delay(wait)
        }
    }

    private fun nowSec() = System.currentTimeMillis() / 1000

    /**
     * iRail renvoie des 504 par salves de quelques secondes : on réessaie deux fois avant
     * d'attendre le tour suivant. null = échec, le panneau garde les derniers trains.
     */
    private suspend fun fetchTrains(route: TrainRoute, config: TransportConfig): TrainBoard? {
        repeat(SNCB_ATTEMPTS) { attempt ->
            try {
                return TrainRepository.fetch(route, config.trainsPerRoute)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Dashboard", "SNCB ${route.from} → ${route.to} (essai ${attempt + 1}/$SNCB_ATTEMPTS): ${e.message}")
                if (attempt < SNCB_ATTEMPTS - 1) delay(SNCB_RETRY_MS)
            }
        }
        return null
    }

    /**
     * Après un mouvement de la porte : l'ouverture met quelques secondes à arriver dans le
     * journal Nuki Web. Quelques lectures sur une minute, arrêt dès qu'un nom est trouvé.
     */
    private suspend fun lookForWelcome(detector: WelcomeDetector) {
        var elapsedMs = 0L
        for (atMs in WELCOME_LOOKUPS_MS) {
            delay(atMs - elapsedMs)
            elapsedMs = atMs
            val openings = try {
                detector.newOpenings(NukiWebRepository.fetch(), nowSec())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Dashboard", "Nuki Web: ${e.message}")
                emptyList()
            }
            if (openings.isNotEmpty()) {
                Log.i("Dashboard", "Accueil : ouverture trouvée dans le journal Nuki Web après ${atMs / 1000} s")
                openings.forEach { welcome.show(it.name) }
                return
            }
        }
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private companion object {
        const val SNCB_ATTEMPTS = 3
        const val SNCB_RETRY_MS = 5_000L
        /** Lectures du journal Nuki Web après un mouvement de la porte (depuis ce mouvement). */
        val WELCOME_LOOKUPS_MS = listOf(2_000L, 5_000L, 10_000L, 20_000L, 35_000L, 60_000L)
    }
}
