package app.khovanky

import android.app.Application
import app.khovanky.data.GameRepository
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import org.osmdroid.config.Configuration
import java.io.File

class KhovankyApp : Application() {
    companion object {
        /** Null when the build has no Firebase settings (see README). */
        var repo: GameRepository? = null
            private set
    }

    override fun onCreate() {
        super.onCreate()
        Configuration.getInstance().apply {
            userAgentValue = packageName
            osmdroidBasePath = File(cacheDir, "osmdroid")
            osmdroidTileCache = File(cacheDir, "osmdroid/tiles")
        }
        if (BuildConfig.FB_API_KEY.isNotBlank() && BuildConfig.FB_APP_ID.isNotBlank() &&
            BuildConfig.FB_PROJECT_ID.isNotBlank()
        ) {
            val app = FirebaseApp.initializeApp(
                this,
                FirebaseOptions.Builder()
                    .setApiKey(BuildConfig.FB_API_KEY)
                    .setApplicationId(BuildConfig.FB_APP_ID)
                    .setProjectId(BuildConfig.FB_PROJECT_ID)
                    .build(),
            )
            repo = GameRepository(FirebaseFirestore.getInstance(app), FirebaseAuth.getInstance(app))
        }
    }
}
