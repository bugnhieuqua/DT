package com.example

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Process
import com.example.core.EngineStatus
import com.example.data.PreferencesRepository
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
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

    private val _isAnyDtUiVisible = MutableStateFlow(false)
    val isAnyDtUiVisible: StateFlow<Boolean> = _isAnyDtUiVisible.asStateFlow()

    private var startedActivityCount = 0

    override fun onCreate() {
        super.onCreate()
        preferencesRepository = PreferencesRepository(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                if (activity is MainActivity || activity is BubblePanelActivity) {
                    startedActivityCount++
                    _isAnyDtUiVisible.value = startedActivityCount > 0
                }
            }

            override fun onActivityStopped(activity: Activity) {
                if (activity is MainActivity || activity is BubblePanelActivity) {
                    startedActivityCount = (startedActivityCount - 1).coerceAtLeast(0)
                    _isAnyDtUiVisible.value = startedActivityCount > 0
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
        initEngineAsync()
    }

    fun initEngineAsync() {
        if (_engineStatus.value is EngineStatus.Ready) return
        _engineStatus.value = EngineStatus.Initializing
        appScope.launch {
            delay(300L)
            val prevPriority = Process.getThreadPriority(Process.myTid())
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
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
            } finally {
                runCatching { Process.setThreadPriority(prevPriority) }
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
