package com.zumi.notes

import android.app.Application
import com.zumi.notes.pdf.PdfStore

class ZumiApp : Application() {
    override fun onCreate() {
        super.onCreate()
        PdfStore.init(this)
    }
}
