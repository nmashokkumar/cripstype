package com.crisptype.android

import android.text.InputType

/**
 * Identifies banking, UPI payment, and sensitive credential input contexts so the
 * accessibility overlay hides immediately and avoids interfering with payment apps.
 */
object BankingAppDetector {
    private val SENSITIVE_PAYMENT_AND_BANK_PACKAGES = setOf(
        // Indian UPI & Wallet apps
        "com.enstage.wibmo.hdfc", // HDFC PayZapp
        "com.snapwork.hdfc", // HDFC MobileBanking
        "com.hdfcbank.android.now", // HDFC New MobileBanking
        "com.google.android.apps.nbu.paisa.user", // Google Pay
        "com.phonepe.app", // PhonePe
        "com.phonepe.app.business", // PhonePe Business
        "net.one97.paytm", // Paytm
        "com.paytmmall",
        "in.org.npci.upiapp", // BHIM UPI
        "com.dreamplug.androidapp", // CRED
        "com.sbi.lotusintouch", // YONO SBI
        "com.sbi.SBIFreedomPlus", // YONO Lite SBI
        "com.csam.icici.bank.imobile", // iMobile Pay
        "com.axis.mobile", // Axis Mobile
        "com.msf.kbank.mobile", // Kotak Bank
        "com.indusind.indie", // INDIE by IndusInd
        "com.federalbank.fedmobile",
        "com.canarabank.mobility",
        "com.bankofbaroda.mconnect",
        "in.hsbc.hsbcindia",
        // Global banking & wallets
        "com.chase.sig.android",
        "com.infonow.bofa",
        "com.wf.wellsfargomobile",
        "com.citi.citimobile",
        "com.revolut.revolut",
        "com.paypal.android.p2pmobile",
        "com.venmo",
        "com.squareup.cash",
        "com.transferwise.android",
    )

    private val SENSITIVE_KEYWORDS = listOf(
        "payzapp",
        "phonepe",
        "paytm",
        "bhim",
        "netbank",
        "mobilebanking",
        "mbanking",
        "yono",
        "imobile",
        "hdfc",
        "icici",
        "sbi",
        "axisbank",
        "kotak",
        "authenticator",
        "keepass",
        "1password",
        "bitwarden",
        "dashlane",
        "lastpass",
        "npci",
        "razorpay",
        "cashfree",
        "payu",
        "applock",
        "app.lock",
        "vault",
        "locker",
        "biometric",
        "credential",
        "upi",
        "wallet",
        "fintech",
        "zerodha",
        "groww",
        "upstox",
        "angelone",
    )

    fun isRestrictedPackage(packageName: String?): Boolean {
        val pkg = packageName?.trim()?.lowercase().orEmpty()
        if (pkg.isEmpty()) return false
        if (pkg in SENSITIVE_PAYMENT_AND_BANK_PACKAGES) return true
        if (pkg == "com.android.systemui" || pkg == "com.android.settings") return true
        return SENSITIVE_KEYWORDS.any { kw -> pkg.contains(kw) }
    }

    private val NON_DICTATION_SHELL_PACKAGES = setOf(
        "com.google.android.documentsui",
        "com.android.documentsui",
        "com.google.android.apps.nbu.files",
        "com.motorola.launcher3",
        "com.google.android.apps.nexuslauncher",
        "com.android.launcher3",
        "com.sec.android.app.launcher",
        "com.miui.home",
    )

    fun isIgnoredOverlayPackage(packageName: String?): Boolean {
        val pkg = packageName?.trim()?.lowercase().orEmpty()
        if (pkg.isEmpty()) return false
        if (pkg in NON_DICTATION_SHELL_PACKAGES) return true
        return pkg.contains("launcher") || pkg.contains("inputmethod") || pkg.contains("gboard")
    }

    fun isPasswordInput(inputType: Int): Boolean {
        val klass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return when (klass) {
            InputType.TYPE_CLASS_TEXT ->
                variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            InputType.TYPE_CLASS_NUMBER ->
                variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }
}
