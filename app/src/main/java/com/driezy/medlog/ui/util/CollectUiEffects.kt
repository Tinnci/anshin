package com.driezy.medlog.ui.util

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * 生命周期安全的一次性 UI 事件收集器。
 *
 * 仅在 [Lifecycle.State.STARTED] 以上收集，并在 [Dispatchers.Main.immediate] 上分发，
 * 避免后台消费导致导航/弹窗丢失或配置变更期间丢事件。
 */
@Composable
fun <T> CollectUiEffects(flow: Flow<T>?, onEffect: suspend (T) -> Unit) {
    if (flow == null) return
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnEffect by rememberUpdatedState(onEffect)
    LaunchedEffect(flow, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            withContext(Dispatchers.Main.immediate) {
                flow.collect { effect ->
                    currentOnEffect(effect)
                }
            }
        }
    }
}
