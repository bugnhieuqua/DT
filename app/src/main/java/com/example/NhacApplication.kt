package com.example

import android.app.Application
import com.example.core.EngineStatus
import com.example.data.PreferencesRepository
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class NhacApplication : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var preferencesRepository: PreferencesRepository
        private set

    private val _engineStatus = MutableStateFlow<EngineStatus>(EngineStatus.Initializing)
    val engineStatus: StateFlow<EngineStatus> = _engineStatus.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        preferencesRepository = PreferencesRepository(this)
        initEngineAsync()
    }

    fun initEngineAsync() {
        if (_engineStatus.value is EngineStatus.Ready) return
        _engineStatus.value = EngineStatus.Initializing
        appScope.launch {
            try {
                YoutubeDL.getInstance().init(this@NhacApplication)
                FFmpeg.getInstance().init(this@NhacApplication)
                val version = try {
                    YoutubeDL.getInstance().version(this@NhacApplication)
                } catch (_: Exception) {
                    null
                }
                _engineStatus.value = EngineStatus.Ready(version)
            } catch (e: Throwable) {
                val msg = e.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Không đủ dung lượng hoặc lỗi giải nén thư viện"
                _engineStatus.value = EngineStatus.Error(msg)
            }
        }
    }

    suspend fun updateYtDlp(): Result<YoutubeDL.UpdateStatus> {
        val currentVersion = (_engineStatus.value as? EngineStatus.Ready)?.version
        _engineStatus.value = EngineStatus.Updating(currentVersion)
        return try {
            val status = YoutubeDL.getInstance().updateYoutubeDL(
                this,
                YoutubeDL.UpdateChannel.STABLE
            ) ?: YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE
            val newVersion = try {
                YoutubeDL.getInstance().version(this)
            } catch (_: Exception) {
                currentVersion
            }
            _engineStatus.value = EngineStatus.Ready(newVersion)
            Result.success(status)
        } catch (e: Throwable) {
            _engineStatus.value = EngineStatus.Ready(currentVersion)
            Result.failure(e)
        }
    }
}
