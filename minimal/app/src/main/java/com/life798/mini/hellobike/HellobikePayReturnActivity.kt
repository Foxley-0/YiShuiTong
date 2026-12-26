package com.life798.mini.hellobike

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.life798.mini.MainActivity

/** Payment return links only bring the existing app task forward. The UI queries the order server-side. */
class HellobikePayReturnActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.data
        if (intent.action != Intent.ACTION_VIEW || uri?.scheme != packageName || uri.host != "hellobike-pay" ||
            uri.path !in setOf("/paysign", "/paysign/success", "/paysign/fail")) {
            finish()
            return
        }
        startActivity(Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            action = ACTION_PAYMENT_RETURN
        })
        finish()
    }

    companion object {
        const val ACTION_PAYMENT_RETURN = "com.life798.mini.action.HELLOBIKE_PAYMENT_RETURN"
    }
}
