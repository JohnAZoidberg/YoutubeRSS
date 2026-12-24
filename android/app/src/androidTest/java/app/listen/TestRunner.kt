package app.listen

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.runner.AndroidJUnitRunner

class TestApp : ListenApp() {
    override val library by lazy { Room.inMemoryDatabaseBuilder(this, Store::class.java).build().library() }
}

class TestRunner : AndroidJUnitRunner() {
    override fun newApplication(cl: ClassLoader?, className: String?, context: Context?): Application =
        super.newApplication(cl, TestApp::class.java.name, context)
}
