package gadgetlab.app

import android.app.Application

class LabApp : Application() {
    lateinit var lab: Lab
        private set

    override fun onCreate() {
        super.onCreate()
        lab = Lab(this)
    }
}
