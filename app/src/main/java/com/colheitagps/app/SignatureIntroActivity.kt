package com.colheitagps.app

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.VideoView

/**
 * Entrada visual apenas: não autentica, não lê registros e não inicia a rede.
 * A tela de acesso existente continua sendo a única responsável pela autorização.
 */
class SignatureIntroActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var video: VideoView? = null
    private var resumed = false
    private var readyToContinue = false
    private var navigated = false
    private val timeout = Runnable { completeIntro() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Evita criar outra sessão ao usar o ícone com o mapa já aberto.
        if (!isTaskRoot && intent.action == Intent.ACTION_MAIN &&
            intent.hasCategory(Intent.CATEGORY_LAUNCHER)) {
            finish()
            return
        }
        val forest = Color.rgb(8, 23, 18)
        window.statusBarColor = forest
        window.navigationBarColor = forest
        if (savedInstanceState != null) {
            readyToContinue = true
            return
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(forest)
        }
        val player = VideoView(this)
        video = player
        root.addView(player, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        val skip = View(this).apply {
            contentDescription = "Pular assinatura DM Agro"
            isFocusable = true
            setOnClickListener { completeIntro() }
        }
        root.addView(skip, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        handler.postDelayed(timeout, 5500L)
        try {
            player.setOnPreparedListener { media ->
                if (video === player && !readyToContinue && !isFinishing) {
                    media.isLooping = false
                    if (resumed) player.start()
                }
            }
            player.setOnCompletionListener { completeIntro() }
            player.setOnErrorListener { _, _, _ ->
                completeIntro()
                true
            }
            player.setVideoURI(Uri.parse("android.resource://$packageName/${R.raw.dm_agro_abertura}"))
        } catch (_: Exception) {
            completeIntro()
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        if (readyToContinue) {
            openLogin()
        } else {
            // VideoView lembra o estado desejado mesmo antes de terminar o preparo.
            try { video?.start() } catch (_: Exception) { completeIntro() }
        }
    }

    private fun completeIntro() {
        readyToContinue = true
        releaseVideo()
        if (resumed) openLogin()
    }

    private fun openLogin() {
        if (navigated || isFinishing || isDestroyed) return
        navigated = true
        startActivity(Intent(this, LoginActivity::class.java))
        finish()
    }

    private fun releaseVideo() {
        handler.removeCallbacks(timeout)
        val current = video ?: return
        video = null
        current.setOnPreparedListener(null)
        current.setOnCompletionListener(null)
        current.setOnErrorListener(null)
        try { current.stopPlayback() } catch (_: Exception) { }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { completeIntro() }

    override fun onPause() {
        resumed = false
        // Não abre tela de acesso enquanto o usuário está em outro aplicativo.
        readyToContinue = true
        releaseVideo()
        super.onPause()
    }

    override fun onDestroy() {
        releaseVideo()
        super.onDestroy()
    }
}
