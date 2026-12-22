package cl.bloqueador

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.widget.*

class MainActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val text = TextView(this).apply {
            textSize = 18f
            text = "Bloquea sitios de apuestas usando una VPN local. " +
                "Las consultas de direcciones permitidas se resuelven con 1.1.1.1 (Cloudflare)."
        }
        val button = Button(this).apply {
            text = "Activar bloqueo"
            setOnClickListener {
                val ask = VpnService.prepare(this@MainActivity)
                if (ask != null) startActivityForResult(ask, 1) else start()
            }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
            addView(text); addView(button)
        })
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        if (request == 1 && result == RESULT_OK) start()
    }

    private fun start() {
        startService(Intent(this, BlockVpnService::class.java))
        Toast.makeText(this, "Bloqueo activado", Toast.LENGTH_LONG).show()
    }
}
