package co.freno.app

import android.app.Application
import co.freno.app.data.FrenoDatabase
import co.freno.app.data.FrenoRepository

class FrenoApp : Application() {
    val repository: FrenoRepository by lazy { FrenoRepository(FrenoDatabase.build(this), getSharedPreferences("freno", MODE_PRIVATE)) }
}
