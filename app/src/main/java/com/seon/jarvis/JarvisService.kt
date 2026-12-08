package com.seon.jarvis

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Calendar
import java.util.Locale

/**
 * Layanan latar belakang (foreground service) dengan dua mode:
 *
 *  - SIAGA : hanya menunggu kata "Seon aktif". Tidak menjawab apa pun yang lain.
 *  - AKTIF : menjawab "jam berapa" dengan suara, sampai kamu bilang "Seon off".
 *
 * Kalau headset Bluetooth (TWS) terhubung, mikrofon dan suara dialihkan ke sana.
 */
class JarvisService : Service(), TextToSpeech.OnInitListener {

    companion object {
        const val ACTION_START = "com.seon.jarvis.START"
        const val ACTION_STOP = "com.seon.jarvis.STOP"

        const val PREFS = "seon"
        const val PREF_USE_BT = "use_bt"

        private const val CHANNEL_ID = "seon_listening"
        private const val NOTIF_ID = 1
        private const val UTTERANCE_ID = "seon_say"

        /** Dibaca MainActivity: apakah layanan sedang berjalan (siaga atau aktif). */
        @Volatile
        var running: Boolean = false
            private set

        /** Dibaca MainActivity: true = mode AKTIF, false = mode SIAGA. */
        @Volatile
        var active: Boolean = false
            private set

        // Variasi hasil dengar untuk kata "Seon" (mesin suara sering menulisnya berbeda-beda).
        private val NAME_VARIANTS = listOf(
            "seon", "sion", "sean", "seyon", "siyon", "zeon", "ceon", "sieon", "shion", "scion", "seion"
        )
        private val SLEEP_WORDS = listOf(
            "nonaktif", "tidakaktif", "matikan", "mati", "off", "of", "stop", "berhenti", "tidur", "diam"
        )
        private val WAKE_WORDS = listOf(
            "aktifkan", "aktif", "active", "nyala", "hidup", "bangun", "on"
        )
    }

    private enum class Command { WAKE, SLEEP, NONE }

    private val handler = Handler(Looper.getMainLooper())
    private val audio by lazy { getSystemService(AUDIO_SERVICE) as AudioManager }

    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speaking = false
    private var destroyed = false
    private var handledThisRound = false
    private var wakeLock: PowerManager.WakeLock? = null

    private var btRouted = false
    private val mutedStreams = mutableSetOf<Int>()

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate() {
        super.onCreate()
        createChannel()
        tts = TextToSpeech(this, this)

        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Seon:listening").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (e: Exception) {
            // Biasanya karena izin mikrofon belum diberikan.
            stopSelf()
            return START_NOT_STICKY
        }

        running = true
        active = false // selalu mulai dari SIAGA
        startListening()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        destroyed = true
        running = false
        active = false
        handler.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        recognizer = null
        tts?.stop()
        tts?.shutdown()
        tts = null
        unmuteBeep()
        clearBluetoothRoute()
        wakeLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    // ---------------------------------------------------------------- TTS

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        val engine = tts ?: return

        val result = engine.setLanguage(Locale("id", "ID"))
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            // Suara Indonesia belum terpasang -> pakai bahasa bawaan perangkat.
            engine.setLanguage(Locale.getDefault())
        }

        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) = resumeListening()
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = resumeListening()
        })
        ttsReady = true
    }

    private fun speak(text: String) {
        val engine = tts
        if (!ttsReady || engine == null) {
            resumeListening()
            return
        }
        speaking = true
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE_ID)
    }

    private fun resumeListening() {
        handler.post {
            speaking = false
            // Jeda sebentar supaya sisa suara TTS tidak ikut terdengar mikrofon.
            scheduleRestart(600)
        }
    }

    // ---------------------------------------------------------------- speech recognition

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onPartialResults(partialResults: Bundle?) {
            handleResults(partialResults)
        }

        override fun onResults(results: Bundle?) {
            if (!handleResults(results)) scheduleRestart(300)
        }

        override fun onError(error: Int) {
            when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> stopSelf()
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> scheduleRestart(300)
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                    recognizer?.destroy()
                    recognizer = null
                    scheduleRestart(1500)
                }
                else -> scheduleRestart(2000)
            }
        }
    }

    private fun startListening() {
        if (destroyed || speaking) return

        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            scheduleRestart(5000)
            return
        }

        // Kalau baru saja dialihkan ke TWS, beri waktu link Bluetooth tersambung dulu.
        if (updateBluetoothRoute()) {
            scheduleRestart(1500)
            return
        }

        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this).also {
                it.setRecognitionListener(listener)
            }
        }

        handledThisRound = false
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "id-ID")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            // Petunjuk untuk mesin suara (Android 13+): kata yang kemungkinan besar diucapkan.
            putStringArrayListExtra(
                "android.speech.extra.BIAS_STRINGS",
                arrayListOf("Seon", "Seon aktif", "Seon off", "jam berapa")
            )
        }
        try {
            muteBeep()
            recognizer?.startListening(intent)
        } catch (e: Exception) {
            recognizer?.destroy()
            recognizer = null
            scheduleRestart(2000)
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        if (destroyed) return
        handler.removeCallbacks(restartRunnable)
        handler.postDelayed(restartRunnable, delayMs)
    }

    private val restartRunnable = Runnable { startListening() }

    // ---------------------------------------------------------------- perintah

    /** @return true kalau ada perintah yang dikenali dan sedang ditanggapi. */
    private fun handleResults(bundle: Bundle?): Boolean {
        if (handledThisRound || speaking) return false
        val texts = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return false

        val commands = texts.map { parseCommand(it) }

        return when {
            // "Seon off" -> kembali SIAGA (hanya kalau sedang AKTIF)
            active && commands.contains(Command.SLEEP) -> {
                respond { setActive(false); "Seon off." }
                true
            }
            // "Seon aktif" -> mulai AKTIF (hanya kalau sedang SIAGA)
            !active && commands.contains(Command.WAKE) -> {
                respond { setActive(true); "Seon aktif. Silakan bertanya." }
                true
            }
            // "Jam berapa" -> hanya dijawab saat AKTIF
            active && texts.any { isAskingTime(it) } -> {
                respond { timeSentence() }
                true
            }
            else -> false
        }
    }

    private inline fun respond(buildText: () -> String) {
        handledThisRound = true
        handler.removeCallbacks(restartRunnable)
        recognizer?.cancel()
        speak(buildText())
    }

    /**
     * Mengenali "Seon aktif" / "Seon off" dengan toleran terhadap salah dengar,
     * misalnya "Sion aktif", "Seon of", "Se on off".
     */
    private fun parseCommand(raw: String): Command {
        val n = raw.lowercase(Locale.ROOT).filter { it.isLetter() }

        var bestIndex = -1
        var nameLen = 0
        for (v in NAME_VARIANTS) {
            val i = n.indexOf(v)
            if (i >= 0 && (bestIndex < 0 || i < bestIndex)) {
                bestIndex = i
                nameLen = v.length
            }
        }
        if (bestIndex < 0) return Command.NONE

        val rest = n.substring(bestIndex + nameLen)
        if (rest.isEmpty()) return Command.NONE

        // Cek SLEEP dulu, karena "nonaktif" mengandung kata "aktif".
        if (SLEEP_WORDS.any { rest.contains(it) }) return Command.SLEEP
        if (WAKE_WORDS.any { rest.contains(it) }) return Command.WAKE
        return Command.NONE
    }

    private fun isAskingTime(raw: String): Boolean {
        val t = raw.lowercase(Locale.ROOT)
        return t.contains("berapa") && (t.contains("jam") || t.contains("pukul"))
    }

    private fun setActive(value: Boolean) {
        active = value
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
            .notify(NOTIF_ID, buildNotification())
    }

    // ---------------------------------------------------------------- jawaban

    private fun timeSentence(): String {
        val now = Calendar.getInstance()
        val hour24 = now.get(Calendar.HOUR_OF_DAY)
        val minute = now.get(Calendar.MINUTE)
        val hour12 = if (hour24 % 12 == 0) 12 else hour24 % 12

        val period = when (hour24) {
            in 4..10 -> "pagi"
            in 11..14 -> "siang"
            in 15..17 -> "sore"
            else -> "malam"
        }

        return if (minute == 0) {
            "Sekarang jam $hour12 tepat, $period."
        } else {
            "Sekarang jam $hour12 lewat $minute menit, $period."
        }
    }

    // ---------------------------------------------------------------- bunyi bip

    /**
     * Meredam bunyi "bip" saat pengenal suara mulai mendengar.
     * Hanya sebentar (1 detik) dan hanya untuk stream yang memang belum senyap,
     * lalu dikembalikan lagi. Sifatnya usaha terbaik: tidak semua HP bisa diredam.
     */
    private fun muteBeep() {
        for (stream in intArrayOf(AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_SYSTEM)) {
            try {
                if (!audio.isStreamMute(stream)) {
                    audio.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, 0)
                    mutedStreams += stream
                }
            } catch (e: Exception) {
                // Tidak diizinkan di HP ini (misalnya mode Jangan Ganggu) -> abaikan.
            }
        }
        handler.removeCallbacks(unmuteRunnable)
        handler.postDelayed(unmuteRunnable, 1000)
    }

    private val unmuteRunnable = Runnable { unmuteBeep() }

    private fun unmuteBeep() {
        for (stream in mutedStreams) {
            try {
                audio.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, 0)
            } catch (e: Exception) {
                // abaikan
            }
        }
        mutedStreams.clear()
    }

    // ---------------------------------------------------------------- TWS / Bluetooth

    private fun useBluetoothPref(): Boolean =
        getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(PREF_USE_BT, true)

    /**
     * Mengalihkan mikrofon + suara ke headset Bluetooth bila terhubung (dan saklar di aplikasi aktif);
     * melepas pengalihan bila headset dicabut atau saklar dimatikan.
     *
     * @return true kalau pengalihan BARU saja dipasang (perlu jeda agar link tersambung).
     */
    @Suppress("DEPRECATION")
    private fun updateBluetoothRoute(): Boolean {
        if (!useBluetoothPref()) {
            clearBluetoothRoute()
            return false
        }

        val connected = isBluetoothHeadsetConnected()
        if (!connected) {
            clearBluetoothRoute()
            return false
        }
        if (btRouted) return false

        return try {
            if (Build.VERSION.SDK_INT >= 31) {
                val device = audio.availableCommunicationDevices.firstOrNull { isBluetoothVoice(it) }
                    ?: return false
                audio.mode = AudioManager.MODE_IN_COMMUNICATION
                btRouted = audio.setCommunicationDevice(device)
            } else {
                audio.mode = AudioManager.MODE_IN_COMMUNICATION
                audio.startBluetoothSco()
                audio.isBluetoothScoOn = true
                btRouted = true
            }
            btRouted
        } catch (e: Exception) {
            // Mis. izin Bluetooth belum diberikan -> tetap pakai mikrofon HP.
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun clearBluetoothRoute() {
        if (!btRouted) return
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                audio.clearCommunicationDevice()
            } else {
                audio.isBluetoothScoOn = false
                audio.stopBluetoothSco()
            }
            audio.mode = AudioManager.MODE_NORMAL
        } catch (e: Exception) {
            // abaikan
        }
        btRouted = false
    }

    private fun isBluetoothVoice(d: AudioDeviceInfo): Boolean =
        d.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            (Build.VERSION.SDK_INT >= 31 && d.type == AudioDeviceInfo.TYPE_BLE_HEADSET)

    private fun isBluetoothHeadsetConnected(): Boolean = try {
        if (Build.VERSION.SDK_INT >= 31) {
            audio.availableCommunicationDevices.any { isBluetoothVoice(it) }
        } else {
            audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { isBluetoothVoice(it) }
        }
    } catch (e: Exception) {
        false
    }

    // ---------------------------------------------------------------- notifikasi

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel),
            NotificationManager.IMPORTANCE_LOW
        )
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, JarvisService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(getString(if (active) R.string.notif_title_active else R.string.notif_title_standby))
            .setContentText(getString(if (active) R.string.notif_text_active else R.string.notif_text_standby))
            .setContentIntent(openApp)
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_notif),
                    getString(R.string.notif_stop),
                    stop
                ).build()
            )
            .build()
    }
}
