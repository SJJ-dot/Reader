package com.sjianjun.reader.module.bookcity

import android.content.Context
import android.util.AttributeSet
import android.view.ContextMenu
import android.webkit.WebView
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import sjj.alog.Log
import kotlin.coroutines.resume


var WebView.currentHost: String?
    get() = (this as? MyWebView)?.currentHost
    set(url) {
        if (this is MyWebView) {
            currentHost = url
        }
    }

var WebView.isBlank: Boolean?
    get() = (this as? MyWebView)?.isBlank
    set(value) {
        if (this is MyWebView) {
            isBlank = value
        }
    }

class MyWebView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : WebView(context, attrs, defStyleAttr) {
    init {
        // 点击网页内输入框时需要 WebView 可获取焦点并提供输入连接，否则会
        // "Ignoring showSoftInput() as view=...WebView... is not served" 不弹输入法。
        isFocusable = true
        isFocusableInTouchMode = true
    }

    var currentHost: String? = null
        set(url) {
            val u = url?.toHttpUrlOrNull()
            // 纯 IP 站点 topPrivateDomain() 返回 null，退化为 host（IP 本身）。
            // 否则 currentHost 永远为 null，使站内链接在 showBlockDialog 中被误判为跨域而频繁弹窗。
            field = u?.topPrivateDomain() ?: u?.host
        }

    var isBlank: Boolean? = null
    /**
     * 强制刷新目标 URL。先加载 about:blank 丢弃损坏状态，再加载此 URL；
     * 历史跳过由 CustomWebView 维护：about:blank 与刷新前损坏页会被标记为可跳过。
     */
    var forceReloadTargetUrl: String? = null

    var isDestroyed = false
        private set

    /** 页面滚动回调：(scrollX, scrollY, oldScrollX, oldScrollY)，供外层绘制竖直滚动条 */
    var onScrollCallback: ((Int, Int, Int, Int) -> Unit)? = null

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        onScrollCallback?.invoke(l, t, oldl, oldt)
    }

    /** 对外暴露 WebView 的滚动范围/可视高度/当前偏移（系统方法为 protected） */
    fun verticalScrollRange(): Int = computeVerticalScrollRange()
    fun verticalScrollExtent(): Int = computeVerticalScrollExtent()
    fun verticalScrollOffset(): Int = computeVerticalScrollOffset()

    override fun onCheckIsTextEditor(): Boolean = true

    /**
     * 屏蔽 WebView 默认的长按上下文菜单（及其“拖拽链接”效果），
     * 链接（含链接包裹图片）的长按统一走 CustomWebView 的自定义菜单。
     * 其它类型（图片、输入框等）仍交给默认处理。
     */
    override fun onCreateContextMenu(menu: ContextMenu?) {
        val type = hitTestResult?.type ?: return super.onCreateContextMenu(menu)
        // 链接（含链接包裹图片）的长按统一走自定义菜单，屏蔽 WebView 默认的
        // 上下文菜单及其“拖拽链接”效果；其它类型仍交给默认处理
        if (type == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
            type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
        ) {
            return
        }
        super.onCreateContextMenu(menu)
    }

    override fun destroy() {
        super.destroy()
        isDestroyed = true
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        // 避免 WebView 内存泄漏
        stopLoading()
        settings.javaScriptEnabled = false
        clearHistory()
        removeAllViews()
        destroy()
    }
}

suspend fun WebView.getTitleFromMeta(): String {
    return suspendCancellableCoroutine { continuation ->
        evaluateJavascript(
            """
                javascript:(function() {
                    return document.title
                })()
            """.trimIndent()
        ) {
            Log.i("title:$it")
            if (continuation.isActive) {
                title
                val str = it?.replace("\"", "")?.split(",")?.first()
                if (str.isNullOrBlank() || str == "null") {
                    continuation.resume("")
                } else {
                    continuation.resume(str)
                }
            }

        }

    }
}
