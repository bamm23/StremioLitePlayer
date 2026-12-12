package com.lite.stremioplayer

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import java.util.Locale

class PlayerActivity : Activity() {

    private var player: ExoPlayer? = null
    private lateinit var surfaceView: MemcGLSurfaceView
    private lateinit var subtitleView: SubtitleView
    private lateinit var tvSecondarySubtitle: TextView
    private lateinit var tvStatus: TextView
    private lateinit var quickFeedbackContainer: LinearLayout
    private lateinit var tvQuickFeedback: TextView
    private lateinit var quickSeekBar: ProgressBar
    private lateinit var osdContainer: LinearLayout
    private lateinit var tvTime: TextView
    private lateinit var tvSeekHint: TextView
    private lateinit var seekBar: SeekBar

    private lateinit var btnPlayPause: Button
    private lateinit var btnAudio: Button
    private lateinit var btnSubtitles: Button
    private lateinit var btnAspect: Button
    private lateinit var btnMemc: Button
    private lateinit var btnImage: Button
    private lateinit var btnSubSize: Button
    private lateinit var btnSubBg: Button
    private lateinit var btnSubSync: Button
    private lateinit var btnSecondSub: Button
    private lateinit var btnSearchSubs: Button
    private lateinit var btnReloadSubs: Button

    private val handler = Handler(Looper.getMainLooper())
    private var lastKnownPositionMs: Long = 0L
    private var currentStreamKey: String = ""
    private var currentVideoUri: Uri? = null
    private var backPressedTime: Long = 0L
    private var currentVideoWidth = 0
    private var currentVideoHeight = 0

    // Modos de estirado vertical sin recortar laterales (siempre inicia en Original en cada video nuevo)
    private val aspectLabels = arrayOf("⛶ 16:9", "⛶ Estirar +15%", "⛶ Estirar +25%", "⛶ Estirar +35%", "⛶ Original")
    private val aspectZooms = floatArrayOf(1.00f, 1.15f, 1.25f, 1.35f, 1.00f)
    private var aspectModeIndex = aspectLabels.lastIndex

    // Control de búsqueda progresiva controlada (bloquea retrocesos mientras buscas en SeekBar o pantalla)
    private var isHoldingSeek = false
    private var holdingFromOsdSeekBar = false
    private var pendingSeekMs = 0L
    private var totalSeekDeltaMs = 0L
    private var seekStartElapsedMs = 0L
    private var lastSeekTickElapsedMs = 0L
    private var seekLockUntilElapsedMs = 0L

    // Estado de interpolación MEMC (0 = OFF, 1 = Suave, 2 = Fluido) y control térmico
    private var userMemcMode = MemcRenderer.MODE_FLUID
    private var memcBypassReason: String? = null
    private var thermalTickCounter = 0

    // Ajustes editables de post-procesado de imagen (Nitidez CAS, Contraste, Saturación)
    private val sharpValues = floatArrayOf(0.0f, 0.25f, 0.50f, 0.80f)
    private val sharpLabels = arrayOf("OFF", "Baja", "Media", "Alta")
    private var sharpIndex = 0

    private val contrastValues = floatArrayOf(1.0f, 1.06f, 1.12f, 1.18f, 0.94f)
    private val contrastLabels = arrayOf("Original", "+6%", "+12%", "+18%", "-6%")
    private var contrastIndex = 0

    private val satValues = floatArrayOf(1.0f, 1.08f, 1.16f, 1.25f, 0.90f)
    private val satLabels = arrayOf("Original", "+8%", "+16%", "+25%", "-10%")
    private var satIndex = 0

    // Subtítulos externos + Sincronizador en tiempo real + 2° subtítulo opcional (arriba con ↑)
    private val loadedExternalSubs = mutableListOf<MediaItem.SubtitleConfiguration>()

    private var activeExternalPrimaryUrl: String? = null
    private var primaryExternalCues: List<StremioSubFetcher.SubEntry> = emptyList()
    private var primarySubOffsetMs: Long = 0L
    private var lastRenderedPrimaryText: String? = null

    private var secondarySubUrl: String? = null
    private var secondarySubLabel: String? = null
    private var secondarySubCues: List<StremioSubFetcher.SubEntry> = emptyList()
    private var secondarySubOffsetMs: Long = 0L
    private var isSecondarySubVisible = false
    private var lastRenderedSecondaryText: String? = null

    // Preferencias de apariencia de subtítulos
    private val subSizeValues = floatArrayOf(18f, 22f, 26f, 32f, 38f)
    private val subSizePercentLabels = arrayOf("80%", "100%", "120%", "145%", "170%")
    private var subSizeIndex = 2

    private val subBgValues = intArrayOf(
        Color.TRANSPARENT,        // 0%
        Color.argb(77, 0, 0, 0),  // 30%
        Color.argb(153, 0, 0, 0), // 60%
        Color.BLACK               // 100%
    )
    private val subBgPercentLabels = arrayOf("0%", "30%", "60%", "100%")
    private var subBgIndex = 0

    private val progressRunnable = object : Runnable {
        override fun run() {
            val exo = player
            val now = SystemClock.uptimeMillis()
            if (exo != null && !isHoldingSeek && now >= seekLockUntilElapsedMs) {
                val pos = exo.currentPosition
                val dur = exo.duration
                if (exo.isPlaying && pos > 0) {
                    lastKnownPositionMs = pos
                    savePosition(pos)
                }
                if (osdContainer.visibility == View.VISIBLE && dur > 0) {
                    tvTime.text = "${formatTime(pos)} / ${formatTime(dur)}"
                    seekBar.progress = ((pos * 1000) / dur).toInt().coerceIn(0, 1000)
                }
            }

            thermalTickCounter++
            if (thermalTickCounter >= 30) { // ~30 segundos
                thermalTickCounter = 0
                checkThermalStatus()
            }

            handler.postDelayed(this, 1000)
        }
    }

    // Motor ligero de sincronización para subtítulo externo principal y 2° subtítulo superior
    private val subtitleSyncRunnable = object : Runnable {
        override fun run() {
            val exo = player
            if (exo != null) {
                val pos = exo.currentPosition

                if (activeExternalPrimaryUrl != null) {
                    val text = findCueTextAt(primaryExternalCues, pos - primarySubOffsetMs)
                    if (text != lastRenderedPrimaryText) {
                        lastRenderedPrimaryText = text
                        if (text.isNullOrEmpty()) {
                            subtitleView.setCues(emptyList())
                        } else {
                            subtitleView.setCues(listOf(Cue.Builder().setText(text).build()))
                        }
                    }
                }

                if (isSecondarySubVisible && secondarySubCues.isNotEmpty()) {
                    val secText = findCueTextAt(secondarySubCues, pos - secondarySubOffsetMs)
                    if (secText != lastRenderedSecondaryText) {
                        lastRenderedSecondaryText = secText
                        if (secText.isNullOrEmpty()) {
                            tvSecondarySubtitle.visibility = View.GONE
                        } else {
                            tvSecondarySubtitle.text = secText
                            tvSecondarySubtitle.visibility = View.VISIBLE
                        }
                    }
                }
            }
            handler.postDelayed(this, 150)
        }
    }

    private val hideOsdRunnable = Runnable {
        if (!isHoldingSeek) {
            osdContainer.visibility = View.GONE
        }
    }

    private val hideFeedbackRunnable = Runnable {
        quickFeedbackContainer.visibility = View.GONE
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_player)

        surfaceView = findViewById(R.id.surfaceView)
        subtitleView = findViewById(R.id.subtitleView)
        tvSecondarySubtitle = findViewById(R.id.tvSecondarySubtitle)
        tvStatus = findViewById(R.id.tvStatus)
        quickFeedbackContainer = findViewById(R.id.quickFeedbackContainer)
        tvQuickFeedback = findViewById(R.id.tvQuickFeedback)
        quickSeekBar = findViewById(R.id.quickSeekBar)
        osdContainer = findViewById(R.id.osdContainer)
        tvTime = findViewById(R.id.tvTime)
        tvSeekHint = findViewById(R.id.tvSeekHint)
        seekBar = findViewById(R.id.seekBar)

        btnPlayPause = findViewById(R.id.btnPlayPause)
        btnAudio = findViewById(R.id.btnAudio)
        btnSubtitles = findViewById(R.id.btnSubtitles)
        btnAspect = findViewById(R.id.btnAspect)
        btnMemc = findViewById(R.id.btnMemc)
        btnImage = findViewById(R.id.btnImage)
        btnSubSize = findViewById(R.id.btnSubSize)
        btnSubBg = findViewById(R.id.btnSubBg)
        btnSubSync = findViewById(R.id.btnSubSync)
        btnSecondSub = findViewById(R.id.btnSecondSub)
        btnSearchSubs = findViewById(R.id.btnSearchSubs)
        btnReloadSubs = findViewById(R.id.btnReloadSubs)

        styleUiElements()

        // Cargar preferencias guardadas (el aspecto SIEMPRE inicia en Original)
        val prefs = getSharedPreferences("player_prefs", Context.MODE_PRIVATE)
        subSizeIndex = prefs.getInt("sub_size_index", 2).coerceIn(0, subSizeValues.lastIndex)
        subBgIndex = prefs.getInt("sub_bg_index", 0).coerceIn(0, subBgValues.lastIndex)
        aspectModeIndex = aspectLabels.lastIndex
        val defaultMemc = if (prefs.getBoolean("memc_enabled", true)) MemcRenderer.MODE_FLUID else MemcRenderer.MODE_OFF
        userMemcMode = prefs.getInt("memc_mode", defaultMemc).coerceIn(MemcRenderer.MODE_OFF, MemcRenderer.MODE_FLUID)
        sharpIndex = prefs.getInt("img_sharp_idx", 0).coerceIn(0, sharpValues.lastIndex)
        contrastIndex = prefs.getInt("img_contrast_idx", 0).coerceIn(0, contrastValues.lastIndex)
        satIndex = prefs.getInt("img_sat_idx", 0).coerceIn(0, satValues.lastIndex)

        applySubtitleStyle()
        applyImageEnhancements()
        applyMemcState()
        applyAspectRatio()

        surfaceView.setOnSurfaceReadyListener { surface ->
            player?.setVideoSurface(surface)
        }

        // Interceptar Izquierda/Derecha directamente en la SeekBar para evitar que regrese al punto inicial
        seekBar.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                val direction = if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) 1L else -1L
                when (event.action) {
                    KeyEvent.ACTION_DOWN -> {
                        handleControlledSeek(direction, event.repeatCount, fromOsdSeekBar = true)
                        return@setOnKeyListener true
                    }
                    KeyEvent.ACTION_UP -> {
                        if (isHoldingSeek) {
                            commitControlledSeek()
                        }
                        return@setOnKeyListener true
                    }
                }
            }
            false
        }

        // Soporte táctil / ratón en la barra de progreso
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && !isHoldingSeek) {
                    val dur = player?.duration ?: 0L
                    if (dur > 0) {
                        val target = (dur * progress) / 1000L
                        tvTime.text = "${formatTime(target)} / ${formatTime(dur)}"
                    }
                    resetOsdTimer()
                }
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {
                isHoldingSeek = true
                resetOsdTimer()
            }

            override fun onStopTrackingTouch(sb: SeekBar?) {
                val dur = player?.duration ?: 0L
                if (dur > 0 && sb != null) {
                    pendingSeekMs = (dur * sb.progress) / 1000L
                    holdingFromOsdSeekBar = true
                    commitControlledSeek()
                } else {
                    isHoldingSeek = false
                }
            }
        })

        seekBar.setOnFocusChangeListener { _, hasFocus ->
            updateSeekBarFocusStyle(hasFocus)
            tvSeekHint.text = if (hasFocus) "◀ ▶ Ajustar posición  •  ▼ Volver a botones" else "▲ Sube para mover la barra"
            tvSeekHint.setTextColor(if (hasFocus) Color.parseColor("#FFB74D") else Color.parseColor("#BBBBBB"))
            if (hasFocus) resetOsdTimer()
        }

        // Eventos de botones
        btnPlayPause.setOnClickListener {
            togglePlayPause(showFeedback = false)
            resetOsdTimer()
        }
        btnAudio.setOnClickListener {
            showTrackDialog(C.TRACK_TYPE_AUDIO, "Seleccionar Audio")
        }
        btnSubtitles.setOnClickListener {
            showTrackDialog(C.TRACK_TYPE_TEXT, "Seleccionar Subtítulos")
        }
        btnAspect.setOnClickListener {
            aspectModeIndex = (aspectModeIndex + 1) % aspectLabels.size
            applyAspectRatio()
            resetOsdTimer()
        }
        btnMemc.setOnClickListener {
            if (memcBypassReason != null) {
                Toast.makeText(
                    this,
                    "60 FPS desactivado automáticamente ($memcBypassReason)",
                    Toast.LENGTH_LONG
                ).show()
                resetOsdTimer()
                return@setOnClickListener
            }
            userMemcMode = (userMemcMode + 1) % 3
            getSharedPreferences("player_prefs", Context.MODE_PRIVATE)
                .edit()
                .putInt("memc_mode", userMemcMode)
                .apply()
            applyMemcState()
            resetOsdTimer()
        }
        btnImage.setOnClickListener {
            showImageSettingsDialog()
            resetOsdTimer()
        }
        btnSubSize.setOnClickListener {
            subSizeIndex = (subSizeIndex + 1) % subSizeValues.size
            getSharedPreferences("player_prefs", Context.MODE_PRIVATE)
                .edit()
                .putInt("sub_size_index", subSizeIndex)
                .apply()
            applySubtitleStyle()
            resetOsdTimer()
        }
        btnSubBg.setOnClickListener {
            subBgIndex = (subBgIndex + 1) % subBgValues.size
            getSharedPreferences("player_prefs", Context.MODE_PRIVATE)
                .edit()
                .putInt("sub_bg_index", subBgIndex)
                .apply()
            applySubtitleStyle()
            resetOsdTimer()
        }
        btnSubSync.setOnClickListener {
            showSubtitleSyncDialog()
        }
        btnSecondSub.setOnClickListener {
            showSecondarySubtitleDialog()
        }
        btnSearchSubs.setOnClickListener {
            showManualSubtitleSearchDialog()
        }
        btnReloadSubs.setOnClickListener {
            fetchSubtitlesFromStremioAddons(isManualReload = true)
            resetOsdTimer()
        }

        handleIntent(intent)
    }

    @Suppress("DEPRECATION")
    private fun styleUiElements() {
        val density = resources.displayMetrics.density
        val radius = 10f * density
        val padH = (12 * density).toInt()

        osdContainer.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.argb(180, 10, 10, 14), Color.argb(242, 8, 8, 12))
        )

        quickFeedbackContainer.background = GradientDrawable().apply {
            setColor(Color.argb(220, 14, 14, 20))
            cornerRadius = 18f * density
            setStroke((1.5f * density).toInt(), Color.argb(95, 255, 255, 255))
        }

        quickSeekBar.progressDrawable?.setColorFilter(Color.parseColor("#FF9800"), PorterDuff.Mode.SRC_IN)
        updateSeekBarFocusStyle(false)

        val allButtons = listOf(
            btnPlayPause, btnAudio, btnSubtitles, btnAspect, btnMemc, btnImage,
            btnSubSize, btnSubBg, btnSubSync, btnSecondSub, btnSearchSubs, btnReloadSubs
        )

        for (btn in allButtons) {
            val focusedDrawable = GradientDrawable().apply {
                setColor(Color.parseColor("#FF9800"))
                cornerRadius = radius
                setStroke((2f * density).toInt(), Color.WHITE)
            }
            val normalDrawable = GradientDrawable().apply {
                setColor(Color.argb(65, 255, 255, 255))
                cornerRadius = radius
                setStroke((1f * density).toInt(), Color.argb(85, 255, 255, 255))
            }

            val selector = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), focusedDrawable)
                addState(intArrayOf(android.R.attr.state_pressed), focusedDrawable)
                addState(intArrayOf(), normalDrawable)
            }

            btn.background = selector
            btn.setTextColor(Color.WHITE)
            btn.setPadding(padH, 0, padH, 0)
            btn.setOnFocusChangeListener { v, hasFocus ->
                val b = v as Button
                b.setTextColor(if (hasFocus) Color.BLACK else Color.WHITE)
                v.animate().scaleX(if (hasFocus) 1.06f else 1.0f)
                    .scaleY(if (hasFocus) 1.06f else 1.0f)
                    .setDuration(100)
                    .start()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun updateSeekBarFocusStyle(hasFocus: Boolean) {
        val density = resources.displayMetrics.density
        val accent = if (hasFocus) Color.parseColor("#FF9800") else Color.parseColor("#FFD54F")
        seekBar.progressDrawable?.setColorFilter(accent, PorterDuff.Mode.SRC_IN)
        seekBar.thumb?.setColorFilter(if (hasFocus) Color.WHITE else accent, PorterDuff.Mode.SRC_IN)
        seekBar.background = if (hasFocus) {
            GradientDrawable().apply {
                setColor(Color.argb(45, 255, 152, 0))
                cornerRadius = 8f * density
                setStroke((1.5f * density).toInt(), Color.parseColor("#FF9800"))
            }
        } else {
            null
        }
    }

    private fun applySubtitleStyle() {
        val bgColor = subBgValues[subBgIndex]
        val isTransparentBg = (bgColor == Color.TRANSPARENT)

        val edgeType = if (isTransparentBg) {
            CaptionStyleCompat.EDGE_TYPE_OUTLINE
        } else {
            CaptionStyleCompat.EDGE_TYPE_NONE
        }
        val edgeColor = if (isTransparentBg) Color.BLACK else Color.TRANSPARENT

        subtitleView.setApplyEmbeddedStyles(false)
        subtitleView.setApplyEmbeddedFontSizes(false)
        subtitleView.setStyle(
            CaptionStyleCompat(
                Color.WHITE,
                bgColor,
                Color.TRANSPARENT,
                edgeType,
                edgeColor,
                null
            )
        )
        subtitleView.setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, subSizeValues[subSizeIndex])
        subtitleView.invalidate()

        tvSecondarySubtitle.setTextSize(
            TypedValue.COMPLEX_UNIT_SP,
            (subSizeValues[subSizeIndex] - 2f).coerceAtLeast(16f)
        )

        btnSubSize.text = "Aa ${subSizePercentLabels[subSizeIndex]}"
        btnSubBg.text = "◫ Fondo: ${subBgPercentLabels[subBgIndex]}"
    }

    private fun updateSyncButtonLabel() {
        val sec = primarySubOffsetMs / 1000.0
        val sign = if (primarySubOffsetMs > 0) "+" else ""
        btnSubSync.text = String.format(Locale.US, "⏱ %s%.2fs", sign, sec)
    }

    private fun showSubtitleSyncDialog(forSecondary: Boolean = false) {
        val targetName = if (forSecondary) "2° Subtítulo (Arriba)" else "Subtítulo Principal"
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 24, 36, 16)
        }

        val tvCurrent = TextView(this).apply {
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 20)
        }

        fun refreshText() {
            val offsetMs = if (forSecondary) secondarySubOffsetMs else primarySubOffsetMs
            val sec = offsetMs / 1000.0
            val sign = if (offsetMs > 0) "+" else ""
            val hint = when {
                offsetMs > 0 -> "(Retrasado)"
                offsetMs < 0 -> "(Adelantado)"
                else -> "(Sin desfase)"
            }
            tvCurrent.text = String.format(Locale.US, "%s: %s%.2f s %s", targetName, sign, sec, hint)
            updateSyncButtonLabel()
        }
        refreshText()

        fun adjust(deltaMs: Long) {
            if (forSecondary) {
                secondarySubOffsetMs += deltaMs
                lastRenderedSecondaryText = null
            } else {
                primarySubOffsetMs += deltaMs
                lastRenderedPrimaryText = null
                if (activeExternalPrimaryUrl == null && primarySubOffsetMs < 0L) {
                    Toast.makeText(
                        this,
                        "Tip: el adelanto negativo (-) requiere un subtítulo externo de Subsense/Addons",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            refreshText()
            resetOsdTimer()
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        val steps = listOf(
            "-1.0s" to -1000L,
            "-0.25s" to -250L,
            "0.0s" to 0L,
            "+0.25s" to 250L,
            "+1.0s" to 1000L
        )

        for ((label, delta) in steps) {
            val b = Button(this).apply {
                text = label
                isFocusable = true
                setOnClickListener {
                    if (delta == 0L) {
                        if (forSecondary) {
                            secondarySubOffsetMs = 0L
                            lastRenderedSecondaryText = null
                        } else {
                            primarySubOffsetMs = 0L
                            lastRenderedPrimaryText = null
                        }
                        refreshText()
                    } else {
                        adjust(delta)
                    }
                }
            }
            row.addView(b)
        }

        container.addView(tvCurrent)
        container.addView(row)

        val builder = AlertDialog.Builder(this)
            .setTitle("Sincronizar Subtítulos")
            .setView(container)
            .setPositiveButton("Listo") { d, _ ->
                d.dismiss()
                resetOsdTimer()
            }

        if (secondarySubCues.isNotEmpty()) {
            val switchLabel = if (forSecondary) "Ajustar Principal" else "Ajustar 2° Sub"
            builder.setNeutralButton(switchLabel) { d, _ ->
                d.dismiss()
                showSubtitleSyncDialog(!forSecondary)
            }
        }

        builder.show()
    }

    private fun showSecondarySubtitleDialog() {
        val labels = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()

        if (secondarySubUrl != null) {
            val toggleText = if (isSecondarySubVisible) "👁 Ocultar 2° subtítulo ahora" else "👁 Mostrar 2° subtítulo ahora"
            labels.add(toggleText)
            actions.add { toggleSecondarySubtitle() }

            labels.add("❌ Quitar 2° subtítulo")
            actions.add {
                secondarySubUrl = null
                secondarySubLabel = null
                secondarySubCues = emptyList()
                secondarySubOffsetMs = 0L
                isSecondarySubVisible = false
                lastRenderedSecondaryText = null
                tvSecondarySubtitle.visibility = View.GONE
                btnSecondSub.text = "📖 2° Sub"
                Toast.makeText(this, "2° subtítulo eliminado", Toast.LENGTH_SHORT).show()
            }
        }

        labels.add("🔍 Buscar subtítulos manualmente por título")
        actions.add { showManualSubtitleSearchDialog() }

        if (loadedExternalSubs.isEmpty()) {
            labels.add("↻ Recargar subtítulos (Subsense / OpenSub)")
            actions.add { fetchSubtitlesFromStremioAddons(isManualReload = true) }
        } else {
            for (sub in loadedExternalSubs) {
                val url = sub.uri.toString()
                val name = sub.label ?: sub.language ?: "Subtítulo externo"
                val check = if (url == secondarySubUrl) "✓ " else ""
                labels.add("$check$name")
                actions.add { loadSecondarySubtitle(url, name) }
            }
        }

        AlertDialog.Builder(this)
            .setTitle("2° Subtítulo (Tecla Arriba ↑)")
            .setItems(labels.toTypedArray()) { _, which ->
                actions[which].invoke()
                resetOsdTimer()
            }
            .show()
    }

    private fun showManualSubtitleSearchDialog() {
        val input = EditText(this).apply {
            hint = "Ej: The Big Bang Theory E10S02 o Inception"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
        }

        val container = FrameLayout(this).apply {
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }

        AlertDialog.Builder(this)
            .setTitle("Buscar subtítulos (Subsense + OpenSub)")
            .setMessage("Escribe o dicta el título (para series agrega S02E10, E10S02 o 2x10):")
            .setView(container)
            .setPositiveButton("Buscar") { _, _ ->
                val query = input.text.toString().trim()
                if (query.isEmpty()) return@setPositiveButton
                Toast.makeText(this, "Buscando '$query'...", Toast.LENGTH_SHORT).show()
                StremioSubFetcher.searchManualTitlesAsync(query) { candidates, err ->
                    if (candidates.isEmpty()) {
                        Toast.makeText(this, err ?: "Sin resultados para '$query'", Toast.LENGTH_LONG).show()
                    } else {
                        showManualCandidatesDialog(candidates)
                    }
                }
            }
            .setNegativeButton("Cancelar") { _, _ -> resetOsdTimer() }
            .show()
    }

    private fun showManualCandidatesDialog(candidates: List<StremioSubFetcher.ManualSearchCandidate>) {
        val labels = candidates.map { c ->
            val typeTag = if (c.type == "series") "Serie" else "Película"
            val epTag = if (c.season != null && c.episode != null) " • S${c.season}E${c.episode}" else ""
            val yearTag = if (c.year.isNotEmpty()) " (${c.year})" else ""
            "[$typeTag] ${c.title}$yearTag$epTag"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Elige la coincidencia exacta")
            .setItems(labels) { _, which ->
                val chosen = candidates[which]
                Toast.makeText(this, "Consultando Subsense y OpenSubtitles...", Toast.LENGTH_SHORT).show()
                StremioSubFetcher.fetchSubtitlesForCandidateAsync(chosen) { newSubs, msg ->
                    if (newSubs.isNotEmpty()) {
                        loadedExternalSubs.clear()
                        loadedExternalSubs.addAll(newSubs)
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                        showTrackDialog(C.TRACK_TYPE_TEXT, "Subtítulos encontrados")
                    } else {
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun loadPrimaryExternalSubtitle(url: String, label: String) {
        Toast.makeText(this, "Cargando subtítulo: $label...", Toast.LENGTH_SHORT).show()
        StremioSubFetcher.downloadAndParseSubtitleAsync(url) { entries, err ->
            if (entries.isNotEmpty()) {
                player?.let { exo ->
                    exo.trackSelectionParameters = exo.trackSelectionParameters
                        .buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                        .build()
                }
                activeExternalPrimaryUrl = url
                primaryExternalCues = entries
                lastRenderedPrimaryText = null
                Toast.makeText(this, "Subtítulo activo: $label", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, err ?: "No se pudo cargar el subtítulo", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadSecondarySubtitle(url: String, label: String) {
        Toast.makeText(this, "Cargando 2° subtítulo: $label...", Toast.LENGTH_SHORT).show()
        StremioSubFetcher.downloadAndParseSubtitleAsync(url) { entries, err ->
            if (entries.isNotEmpty()) {
                secondarySubUrl = url
                secondarySubLabel = label
                secondarySubCues = entries
                secondarySubOffsetMs = 0L
                isSecondarySubVisible = false
                lastRenderedSecondaryText = null
                tvSecondarySubtitle.visibility = View.GONE
                btnSecondSub.text = "📖 2° Sub ✓"
                Toast.makeText(
                    this,
                    "2° subtítulo listo ($label). Presiona ARRIBA (↑) para verlo/ocultarlo",
                    Toast.LENGTH_LONG
                ).show()
            } else {
                Toast.makeText(this, err ?: "No se pudo cargar el 2° subtítulo", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun toggleSecondarySubtitle() {
        if (secondarySubCues.isEmpty()) {
            showQuickFeedback("Sin 2° subtítulo • Elígelo en 📖 2° Sub", showProgress = false, durationMs = 1700L)
            return
        }
        isSecondarySubVisible = !isSecondarySubVisible
        lastRenderedSecondaryText = null
        if (!isSecondarySubVisible) {
            tvSecondarySubtitle.visibility = View.GONE
        }
    }

    private fun findCueTextAt(cues: List<StremioSubFetcher.SubEntry>, timeMs: Long): String? {
        if (cues.isEmpty() || timeMs < 0L) return null
        var low = 0
        var high = cues.lastIndex
        var candidate = -1

        while (low <= high) {
            val mid = (low + high) ushr 1
            if (cues[mid].startMs <= timeMs) {
                candidate = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }

        if (candidate == -1) return null

        val activeLines = mutableListOf<String>()
        var idx = candidate
        while (idx >= 0 && candidate - idx <= 4) {
            val entry = cues[idx]
            if (timeMs in entry.startMs..entry.endMs) {
                activeLines.add(0, entry.text)
            }
            idx--
        }
        return if (activeLines.isEmpty()) null else activeLines.joinToString("\n")
    }

    private fun applyImageEnhancements() {
        surfaceView.setImageEnhancements(
            sharpValues[sharpIndex],
            contrastValues[contrastIndex],
            satValues[satIndex]
        )
        val hasCustom = sharpIndex != 0 || contrastIndex != 0 || satIndex != 0
        btnImage.text = if (hasCustom) "🎨 Imagen *" else "🎨 Imagen"
    }

    private fun showImageSettingsDialog() {
        val options = arrayOf(
            "Nitidez (CAS): ${sharpLabels[sharpIndex]}  [Cambiar]",
            "Contraste: ${contrastLabels[contrastIndex]}  [Cambiar]",
            "Color / Saturación: ${satLabels[satIndex]}  [Cambiar]",
            "Restablecer todo a Original"
        )

        AlertDialog.Builder(this)
            .setTitle("Ajustes de Imagen (En vivo)")
            .setItems(options) { _, which ->
                val editor = getSharedPreferences("player_prefs", Context.MODE_PRIVATE).edit()
                when (which) {
                    0 -> {
                        sharpIndex = (sharpIndex + 1) % sharpValues.size
                        editor.putInt("img_sharp_idx", sharpIndex).apply()
                    }
                    1 -> {
                        contrastIndex = (contrastIndex + 1) % contrastValues.size
                        editor.putInt("img_contrast_idx", contrastIndex).apply()
                    }
                    2 -> {
                        satIndex = (satIndex + 1) % satValues.size
                        editor.putInt("img_sat_idx", satIndex).apply()
                    }
                    3 -> {
                        sharpIndex = 0
                        contrastIndex = 0
                        satIndex = 0
                        editor.putInt("img_sharp_idx", 0)
                            .putInt("img_contrast_idx", 0)
                            .putInt("img_sat_idx", 0)
                            .apply()
                    }
                }
                applyImageEnhancements()
                resetOsdTimer()
                if (which != 3) {
                    showImageSettingsDialog()
                } else {
                    Toast.makeText(this, "Imagen restablecida a Original", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cerrar") { _, _ -> resetOsdTimer() }
            .show()
    }

    private fun togglePlayPause(showFeedback: Boolean) {
        val exo = player ?: return
        if (exo.isPlaying) {
            exo.pause()
            btnPlayPause.text = "▶"
            if (showFeedback) showQuickFeedback("⏸ Pausado", showProgress = false)
        } else {
            exo.play()
            btnPlayPause.text = "⏸"
            if (showFeedback) showQuickFeedback("▶ Reproduciendo", showProgress = false)
        }
    }

    private fun showQuickFeedback(
        text: String,
        showProgress: Boolean = false,
        progressPermille: Int = 0,
        durationMs: Long = 1300L
    ) {
        tvQuickFeedback.text = text
        if (showProgress) {
            quickSeekBar.visibility = View.VISIBLE
            quickSeekBar.progress = progressPermille.coerceIn(0, 1000)
        } else {
            quickSeekBar.visibility = View.GONE
        }
        quickFeedbackContainer.visibility = View.VISIBLE
        handler.removeCallbacks(hideFeedbackRunnable)
        handler.postDelayed(hideFeedbackRunnable, durationMs)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) {
            setIntent(intent)
            handleIntent(intent)
        }
    }

    private fun handleIntent(intent: Intent) {
        val videoUri: Uri? = intent.data
        if (videoUri == null) {
            tvStatus.visibility = View.VISIBLE
            tvStatus.text = "Esperando enlace desde Stremio...\nSelecciona 'Reproducir en reproductor externo' en Stremio."
            return
        }

        // Restablecer aspecto a Original en cada video nuevo
        aspectModeIndex = aspectLabels.lastIndex
        currentVideoWidth = 0
        currentVideoHeight = 0
        applyAspectRatio()

        // Restablecer estado de subtítulos externos, sincronización y 2° subtítulo
        activeExternalPrimaryUrl = null
        primaryExternalCues = emptyList()
        primarySubOffsetMs = 0L
        lastRenderedPrimaryText = null
        subtitleView.setCues(emptyList())
        updateSyncButtonLabel()

        secondarySubUrl = null
        secondarySubLabel = null
        secondarySubCues = emptyList()
        secondarySubOffsetMs = 0L
        isSecondarySubVisible = false
        lastRenderedSecondaryText = null
        tvSecondarySubtitle.visibility = View.GONE
        btnSecondSub.text = "📖 2° Sub"

        currentVideoUri = videoUri
        currentStreamKey = videoUri.path ?: videoUri.toString()

        val intentPos = intent.getIntExtra("position", -1).toLong()
        val savedPos = getSharedPreferences("player_prefs", Context.MODE_PRIVATE)
            .getLong(currentStreamKey, 0L)
        lastKnownPositionMs = if (intentPos > 0) intentPos else savedPos

        loadedExternalSubs.clear()
        loadedExternalSubs.addAll(extractExternalSubtitles(intent))

        initPlayer(videoUri)

        if (loadedExternalSubs.isNotEmpty()) {
            val first = loadedExternalSubs.first()
            loadPrimaryExternalSubtitle(first.uri.toString(), first.label ?: "Subtítulo externo")
        } else {
            fetchSubtitlesFromStremioAddons(isManualReload = false)
        }
    }

    private fun fetchSubtitlesFromStremioAddons(isManualReload: Boolean) {
        val uri = currentVideoUri ?: return
        val intentSubs = extractExternalSubtitles(intent)

        if (isManualReload) {
            Toast.makeText(this, "Buscando subtítulos en Subsense y OpenSubtitles...", Toast.LENGTH_SHORT).show()
        }

        StremioSubFetcher.fetchSubtitlesAsync(intent, uri) { newSubs, statusMessage ->
            if (newSubs.isNotEmpty()) {
                loadedExternalSubs.clear()
                loadedExternalSubs.addAll(intentSubs)
                loadedExternalSubs.addAll(newSubs)
                Toast.makeText(this, statusMessage, Toast.LENGTH_SHORT).show()
            } else if (isManualReload) {
                Toast.makeText(this, statusMessage, Toast.LENGTH_LONG).show()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun extractExternalSubtitles(intent: Intent): List<MediaItem.SubtitleConfiguration> {
        val configs = mutableListOf<MediaItem.SubtitleConfiguration>()
        val subsArray = intent.getParcelableArrayExtra("subs")
        val subsNames = intent.getStringArrayExtra("subs.name")

        subsArray?.forEachIndexed { index, parcelable ->
            if (parcelable is Uri) {
                val label = subsNames?.getOrNull(index) ?: "Subtítulo Externo ${index + 1}"
                val uriStr = parcelable.toString().lowercase(Locale.ROOT)
                val mime = when {
                    uriStr.endsWith(".vtt") -> MimeTypes.TEXT_VTT
                    uriStr.endsWith(".ass") || uriStr.endsWith(".ssa") -> MimeTypes.TEXT_SSA
                    else -> MimeTypes.APPLICATION_SUBRIP
                }
                configs.add(
                    MediaItem.SubtitleConfiguration.Builder(parcelable)
                        .setMimeType(mime)
                        .setLanguage(label)
                        .setLabel(label)
                        .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                        .build()
                )
            }
        }

        val singleSub = intent.getStringExtra("subtitles_location")
        if (!singleSub.isNullOrEmpty()) {
            configs.add(
                MediaItem.SubtitleConfiguration.Builder(Uri.parse(singleSub))
                    .setMimeType(MimeTypes.APPLICATION_SUBRIP)
                    .setLanguage("Subtítulo Stremio")
                    .setLabel("Subtítulo Stremio")
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    .build()
            )
        }
        return configs
    }

    private fun initPlayer(videoUri: Uri) {
        releasePlayer()

        val loadControl = DefaultLoadControl.Builder()
            .setAllocator(DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE))
            .setBufferDurationsMs(4_000, 12_000, 1_500, 3_000)
            .setTargetBufferBytes(14 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(false)
            .setBackBuffer(0, false)
            .build()

        val httpDataSourceFactory = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(25_000)
            .setAllowCrossProtocolRedirects(true)

        val errorPolicy = object : DefaultLoadErrorHandlingPolicy() {
            override fun getMinimumLoadableRetryCount(dataType: Int): Int = 12
        }

        val mediaSourceFactory = DefaultMediaSourceFactory(this)
            .setDataSourceFactory(httpDataSourceFactory)
            .setLoadErrorHandlingPolicy(errorPolicy)

        val renderersFactory = DefaultRenderersFactory(this)
            .setEnableDecoderFallback(true)

        surfaceView.resetFrames()
        memcBypassReason = null
        thermalTickCounter = 0

        player = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .build().apply {
                surfaceView.getVideoSurface()?.let { setVideoSurface(it) }
                addListener(playerListener)

                val mediaItem = MediaItem.Builder()
                    .setUri(videoUri)
                    .build()

                setMediaItem(mediaItem)
                if (lastKnownPositionMs > 0) {
                    seekTo(lastKnownPositionMs)
                }
                prepare()
                playWhenReady = true
            }

        checkThermalStatus()
        applyMemcState()
        applyImageEnhancements()
        applyAspectRatio()
        handler.post(progressRunnable)
        handler.post(subtitleSyncRunnable)
    }

    private val playerListener = object : Player.Listener {
        override fun onCues(cueGroup: androidx.media3.common.text.CueGroup) {
            if (activeExternalPrimaryUrl != null) return

            if (primarySubOffsetMs > 0L) {
                val cuesCopy = cueGroup.cues
                handler.postDelayed({
                    if (activeExternalPrimaryUrl == null) {
                        subtitleView.setCues(cuesCopy)
                    }
                }, primarySubOffsetMs)
            } else {
                subtitleView.setCues(cueGroup.cues)
            }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            currentVideoWidth = videoSize.width
            currentVideoHeight = videoSize.height
            surfaceView.setVideoSize(videoSize.width, videoSize.height)
            evaluateAutoBypass()
            applyAspectRatio()
        }

        override fun onTracksChanged(tracks: Tracks) {
            evaluateAutoBypass()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            surfaceView.setPlaying(isPlaying)
            btnPlayPause.text = if (isPlaying) "⏸" else "▶"
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                surfaceView.resetFrames()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> {
                    tvStatus.visibility = View.VISIBLE
                    tvStatus.text = "Cargando búfer..."
                }
                Player.STATE_READY -> {
                    tvStatus.visibility = View.GONE
                }
                Player.STATE_ENDED -> {
                    savePosition(0L)
                    finish()
                }
                else -> {}
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val exo = player ?: return
            if (exo.currentPosition > 0) {
                lastKnownPositionMs = exo.currentPosition
                savePosition(lastKnownPositionMs)
            }
            tvStatus.visibility = View.VISIBLE
            tvStatus.text = "Microcorte detectado. Reconectando en ${formatTime(lastKnownPositionMs)}..."

            handler.postDelayed({
                player?.let {
                    surfaceView.resetFrames()
                    it.seekTo(lastKnownPositionMs)
                    it.prepare()
                    it.playWhenReady = true
                }
            }, 2500)
        }
    }

    private fun evaluateAutoBypass() {
        val format = player?.videoFormat
        val is4k = currentVideoWidth > 1920 || currentVideoHeight > 1080
        val isHighFps = format != null && format.frameRate > 45f
        val isHdr = format?.colorInfo != null && ColorInfo.isTransferHdr(format.colorInfo)

        val newReason = when {
            memcBypassReason == "Temperatura alta" -> "Temperatura alta"
            is4k -> "Video 4K"
            isHdr -> "Video HDR"
            isHighFps -> "Ya es 50/60 FPS"
            else -> null
        }
        memcBypassReason = newReason
        applyMemcState()
    }

    private fun checkThermalStatus() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        val status = pm.currentThermalStatus

        if (status >= PowerManager.THERMAL_STATUS_MODERATE) {
            if (memcBypassReason != "Temperatura alta") {
                memcBypassReason = "Temperatura alta"
                applyMemcState()
                Toast.makeText(
                    this,
                    "Temperatura alta: 60 FPS pausado para proteger el dispositivo",
                    Toast.LENGTH_LONG
                ).show()
            }
        } else if (status <= PowerManager.THERMAL_STATUS_LIGHT && memcBypassReason == "Temperatura alta") {
            memcBypassReason = null
            evaluateAutoBypass()
        }
    }

    private fun applyMemcState() {
        val effectiveMode = if (memcBypassReason != null) MemcRenderer.MODE_OFF else userMemcMode
        surfaceView.setMemcMode(effectiveMode)
        btnMemc.text = when {
            memcBypassReason != null -> "⚡ 60 FPS: Auto-OFF"
            effectiveMode == MemcRenderer.MODE_SOFT -> "⚡ 60 FPS: Suave"
            effectiveMode == MemcRenderer.MODE_FLUID -> "⚡ 60 FPS: Fluido"
            else -> "⚡ 60 FPS: OFF"
        }
    }

    private fun applyAspectRatio() {
        val isOriginal = (aspectModeIndex == aspectLabels.lastIndex)
        val params = surfaceView.layoutParams as FrameLayout.LayoutParams

        if (!isOriginal || currentVideoWidth == 0 || currentVideoHeight == 0) {
            params.width = FrameLayout.LayoutParams.MATCH_PARENT
            params.height = FrameLayout.LayoutParams.MATCH_PARENT
            params.gravity = Gravity.CENTER
        } else {
            val screenWidth = resources.displayMetrics.widthPixels
            val screenHeight = resources.displayMetrics.heightPixels
            val videoRatio = currentVideoWidth.toFloat() / currentVideoHeight.toFloat()
            val screenRatio = screenWidth.toFloat() / screenHeight.toFloat()
            if (videoRatio > screenRatio) {
                params.width = screenWidth
                params.height = (screenWidth / videoRatio).toInt()
            } else {
                params.height = screenHeight
                params.width = (screenHeight * videoRatio).toInt()
            }
            params.gravity = Gravity.CENTER
        }

        surfaceView.layoutParams = params
        surfaceView.setVerticalZoom(aspectZooms[aspectModeIndex])
        btnAspect.text = aspectLabels[aspectModeIndex]
    }

    private fun showTrackDialog(trackType: @C.TrackType Int, title: String) {
        val exo = player ?: return
        val labels = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()

        if (trackType == C.TRACK_TYPE_TEXT) {
            labels.add("Desactivar subtítulos")
            actions.add {
                activeExternalPrimaryUrl = null
                primaryExternalCues = emptyList()
                lastRenderedPrimaryText = null
                subtitleView.setCues(emptyList())
                exo.trackSelectionParameters = exo.trackSelectionParameters
                    .buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
            }
            labels.add("🔍 Buscar subtítulos manualmente por título")
            actions.add { showManualSubtitleSearchDialog() }

            labels.add("⏱ Sincronizar tiempo de subtítulos (+/-)")
            actions.add { showSubtitleSyncDialog() }

            labels.add("📖 Elegir 2° subtítulo (Tecla Arriba ↑)")
            actions.add { showSecondarySubtitleDialog() }

            labels.add("↻ Recargar subtítulos (Subsense / OpenSub)")
            actions.add { fetchSubtitlesFromStremioAddons(isManualReload = true) }

            // Subtítulos externos de Subsense / OpenSubtitles / Intent
            for (sub in loadedExternalSubs) {
                val url = sub.uri.toString()
                val name = sub.label ?: sub.language ?: "Subtítulo Externo"
                val check = if (url == activeExternalPrimaryUrl) "✓ " else ""
                labels.add("$check$name")
                actions.add { loadPrimaryExternalSubtitle(url, name) }
            }
        }

        // Pistas embebidas en el video
        val groups = exo.currentTracks.groups
        for (group in groups) {
            if (group.type == trackType) {
                for (i in 0 until group.length) {
                    if (group.isTrackSupported(i)) {
                        val format = group.getTrackFormat(i)
                        val lang = format.language?.let { Locale(it).displayLanguage } ?: ""
                        val label = format.label ?: ""
                        val codecs = format.sampleMimeType?.substringAfter("/") ?: ""
                        val isEmbeddedActive = group.isTrackSelected(i) &&
                            (trackType != C.TRACK_TYPE_TEXT || activeExternalPrimaryUrl == null)
                        val selected = if (isEmbeddedActive) "✓ " else ""
                        val displayName = "$selected${listOf(label, lang, codecs).filter { it.isNotEmpty() }.joinToString(" - ")}"
                            .ifBlank { "${selected}Pista ${labels.size + 1}" }

                        labels.add(displayName)
                        actions.add {
                            if (trackType == C.TRACK_TYPE_TEXT) {
                                activeExternalPrimaryUrl = null
                                primaryExternalCues = emptyList()
                                lastRenderedPrimaryText = null
                            }
                            exo.trackSelectionParameters = exo.trackSelectionParameters
                                .buildUpon()
                                .setTrackTypeDisabled(trackType, false)
                                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i))
                                .build()
                        }
                    }
                }
            }
        }

        if (labels.isEmpty()) {
            Toast.makeText(this, "No hay pistas disponibles", Toast.LENGTH_SHORT).show()
            return
        }

        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(labels.toTypedArray()) { _, which ->
                actions[which].invoke()
                resetOsdTimer()
            }
            .show()
    }

    private fun handleControlledSeek(direction: Long, repeat: Int, fromOsdSeekBar: Boolean) {
        val exo = player ?: return
        val dur = exo.duration
        val now = SystemClock.uptimeMillis()

        if (!isHoldingSeek || repeat == 0) {
            isHoldingSeek = true
            holdingFromOsdSeekBar = fromOsdSeekBar
            pendingSeekMs = if (now < seekLockUntilElapsedMs) lastKnownPositionMs else exo.currentPosition
            totalSeekDeltaMs = 0L
            seekStartElapsedMs = now
            lastSeekTickElapsedMs = now
        } else {
            if (now - lastSeekTickElapsedMs < 180L) {
                return
            }
            lastSeekTickElapsedMs = now
        }

        val heldMs = now - seekStartElapsedMs
        val stepMs = when {
            repeat == 0 -> 10_000L
            heldMs < 1_500L -> 10_000L
            heldMs < 3_500L -> 20_000L
            else -> 30_000L
        }

        val nextPos = pendingSeekMs + direction * stepMs
        pendingSeekMs = if (dur > 0) nextPos.coerceIn(0L, dur) else nextPos.coerceAtLeast(0L)
        totalSeekDeltaMs += direction * stepMs

        val permille = if (dur > 0) ((pendingSeekMs * 1000L) / dur).toInt().coerceIn(0, 1000) else 0

        if (fromOsdSeekBar) {
            seekBar.progress = permille
            if (dur > 0) {
                tvTime.text = "${formatTime(pendingSeekMs)} / ${formatTime(dur)}"
            }
            resetOsdTimer()
        } else {
            val arrow = if (direction > 0) "⏩" else "⏪"
            val sign = if (totalSeekDeltaMs >= 0) "+" else "-"
            val absSec = kotlin.math.abs(totalSeekDeltaMs) / 1000L
            val durText = if (dur > 0) " / ${formatTime(dur)}" else ""
            showQuickFeedback(
                text = "$arrow ${sign}${absSec}s  •  ${formatTime(pendingSeekMs)}$durText",
                showProgress = (dur > 0),
                progressPermille = permille,
                durationMs = 1800L
            )
        }
    }

    private fun commitControlledSeek() {
        val wasFromOsd = holdingFromOsdSeekBar
        val target = pendingSeekMs
        isHoldingSeek = false
        holdingFromOsdSeekBar = false
        seekLockUntilElapsedMs = SystemClock.uptimeMillis() + 1600L

        player?.let { exo ->
            surfaceView.resetFrames()
            exo.seekTo(target)
            lastKnownPositionMs = target
            savePosition(target)
        }
        if (wasFromOsd) resetOsdTimer()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val exo = player ?: return super.onKeyDown(keyCode, event)
        val isOsdVisible = osdContainer.visibility == View.VISIBLE

        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (!isOsdVisible) {
                    if (event == null || event.repeatCount == 0) {
                        togglePlayPause(showFeedback = true)
                    }
                    return true
                } else if (seekBar.hasFocus()) {
                    if (event == null || event.repeatCount == 0) {
                        togglePlayPause(showFeedback = false)
                        resetOsdTimer()
                    }
                    return true
                }
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                if (event == null || event.repeatCount == 0) {
                    togglePlayPause(showFeedback = !isOsdVisible)
                }
                if (isOsdVisible) resetOsdTimer()
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (!isOsdVisible) {
                    if (event == null || event.repeatCount == 0) {
                        toggleSecondarySubtitle()
                    }
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (!isOsdVisible) {
                    showOsd()
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val direction = if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) 1L else -1L
                val repeat = event?.repeatCount ?: 0

                if (!isOsdVisible) {
                    handleControlledSeek(direction, repeat, fromOsdSeekBar = false)
                    return true
                }
            }
            KeyEvent.KEYCODE_BACK -> {
                if (isOsdVisible) {
                    osdContainer.visibility = View.GONE
                    return true
                }
                val now = System.currentTimeMillis()
                if (now - backPressedTime < 2000) {
                    savePosition(exo.currentPosition)
                    finish()
                } else {
                    backPressedTime = now
                    Toast.makeText(this, "Presiona ATRÁS otra vez para salir a Stremio", Toast.LENGTH_SHORT).show()
                }
                return true
            }
        }

        if (isOsdVisible) resetOsdTimer()
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (isHoldingSeek && (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            commitControlledSeek()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun showOsd() {
        val exo = player ?: return
        val pos = if (SystemClock.uptimeMillis() < seekLockUntilElapsedMs) lastKnownPositionMs else exo.currentPosition
        val dur = exo.duration
        if (dur > 0) {
            tvTime.text = "${formatTime(pos)} / ${formatTime(dur)}"
            seekBar.progress = ((pos * 1000) / dur).toInt().coerceIn(0, 1000)
        }
        btnPlayPause.text = if (exo.isPlaying) "⏸" else "▶"
        osdContainer.visibility = View.VISIBLE
        btnPlayPause.requestFocus()
        resetOsdTimer()
    }

    private fun resetOsdTimer() {
        handler.removeCallbacks(hideOsdRunnable)
        handler.postDelayed(hideOsdRunnable, 6000)
    }

    private fun savePosition(pos: Long) {
        if (currentStreamKey.isNotEmpty() && pos > 0) {
            getSharedPreferences("player_prefs", Context.MODE_PRIVATE)
                .edit()
                .putLong(currentStreamKey, pos)
                .apply()
        }
    }

    private fun formatTime(ms: Long): String {
        val totalSec = (ms / 1000).coerceAtLeast(0L)
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    }

    private fun releasePlayer() {
        handler.removeCallbacks(progressRunnable)
        handler.removeCallbacks(subtitleSyncRunnable)
        handler.removeCallbacks(hideFeedbackRunnable)
        handler.removeCallbacks(hideOsdRunnable)
        player?.let {
            if (it.currentPosition > 0) savePosition(it.currentPosition)
            it.clearVideoSurface()
            it.release()
        }
        player = null
    }

    override fun onResume() {
        super.onResume()
        surfaceView.onResume()
    }

    override fun onPause() {
        super.onPause()
        surfaceView.onPause()
    }

    override fun onStop() {
        super.onStop()
        player?.pause()
        player?.let {
            if (it.currentPosition > 0) savePosition(it.currentPosition)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        surfaceView.releaseResources()
        releasePlayer()
    }
}
