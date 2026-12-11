package com.sjianjun.reader.module.reader

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Observer
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.RecyclerView.ViewHolder
import com.coorchice.library.SuperTextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.sjianjun.coroutine.withIo
import com.sjianjun.reader.BOOK_TITLE
import com.sjianjun.reader.CHAPTER_INDEX
import com.sjianjun.reader.PAGE_FIRST_LINE
import com.sjianjun.reader.BaseFragment
import com.sjianjun.reader.R
import com.sjianjun.reader.adapter.BaseAdapter
import com.sjianjun.reader.bean.FontInfo
import com.sjianjun.reader.databinding.ItemFontBinding
import com.sjianjun.reader.databinding.ItemReaderSettingPopupActionBinding
import com.sjianjun.reader.databinding.ItemReaderSettingPopupDetailBinding
import com.sjianjun.reader.tts.v2.load.CacheProgress
import com.sjianjun.reader.tts.TtsPlaybackController
import com.sjianjun.reader.tts.TtsPlaybackMode
import com.sjianjun.reader.tts.TtsPlaybackState
import com.sjianjun.reader.databinding.ItemReaderSettingPopupSwitchBinding
import com.sjianjun.reader.databinding.PopupReaderSettingMenuBinding
import com.sjianjun.reader.databinding.ReaderFragmentSettingViewBinding
import com.sjianjun.reader.event.EventBus
import com.sjianjun.reader.event.EventKey
import com.sjianjun.reader.module.main.BookSourceListFragment
import com.sjianjun.reader.module.reader.activity.BookReaderViewModel
import com.sjianjun.reader.preferences.appEssentials
import com.sjianjun.reader.preferences.globalConfig
import com.sjianjun.reader.repository.DbFactory
import com.sjianjun.reader.utils.color
import com.sjianjun.reader.utils.colorText
import com.sjianjun.reader.utils.dp2Px
import com.sjianjun.reader.utils.format
import com.sjianjun.reader.utils.fragmentCreate
import com.sjianjun.reader.utils.glide
import com.sjianjun.reader.utils.htmlToSpanned
import com.sjianjun.reader.utils.toast
import com.sjianjun.reader.view.click
import de.hdodenhof.circleimageview.CircleImageView
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.max
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import sjj.alog.Log
import sjj.novel.view.reader.page.CustomPageStyle
import sjj.novel.view.reader.page.NetPageLoader
import sjj.novel.view.reader.page.PageLoader
import sjj.novel.view.reader.page.PageStyle
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

/*
 * Created by sjj on 2020-07-13
 */
class BookReaderSettingFragment : BaseFragment() {
    var binding: ReaderFragmentSettingViewBinding? = null
    private var settingPopupWindow: PopupWindow? = null

    // 启动系统文件浏览器的请求码
    val adapter = FontAdapter()
    private val REQUEST_CODE_PICK_FONT = 1111
    private val pageLoader: PageLoader by activityViewModels<NetPageLoader>()
    private val readerViewModel: BookReaderViewModel by activityViewModels<BookReaderViewModel>()
    // use TtsService delegator instead of ViewModel instance
    // private val ttsUtil: TtsUtil? by activityViewModels<TtsUtil]()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        return inflater.inflate(R.layout.reader_fragment_setting_view, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding = ReaderFragmentSettingViewBinding.bind(view)
        val bottomSetting = binding?.settingBottomContainer!!
        val root = binding?.root!!
        val topBar = binding?.topBar!!
        ViewCompat.setOnApplyWindowInsetsListener(view) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val cutout = insets.displayCutout
            val safeLeft = maxOf(systemBars.left, cutout?.safeInsetLeft ?: 0)
            val safeTop = maxOf(systemBars.top, cutout?.safeInsetTop ?: 0)
            val safeRight = maxOf(systemBars.right, cutout?.safeInsetRight ?: 0)
            val safeBottom = maxOf(systemBars.bottom, cutout?.safeInsetBottom ?: 0)
            bottomSetting.setPadding(bottomSetting.paddingLeft, bottomSetting.paddingTop, bottomSetting.paddingRight, maxOf(safeBottom, bottomSetting.paddingBottom))
            topBar.setPadding(topBar.paddingLeft, maxOf(topBar.paddingTop, safeTop), topBar.paddingRight, topBar.paddingBottom)
            root.setPadding(safeLeft, 0, safeRight, 0)
            // 朗读时底部图标行会隐藏，导航栏避让改由播放卡片所在的设置区域承担
            bottomSystemInset = safeBottom
            // 边距变化后按当前朗读状态重新摆一次播放卡片
            applyTtsPlayCardState(TtsPlaybackController.state.value)
            insets
        }
        initSpeak()
        initTtsPlayCard()
        initChapterList()
        initChapterError()
        initChapterSync()
        initDayNight()
        initFontSize()
        initLineSpacing()
        initPageStyle()
        initPageModel()
        initFontList()
        initBrowser()
        initSettings()
        initScreenOrientationMode()
        initBrightnessSetting()
        initTopBar()
        initCacheChapter()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        val ttsState = TtsPlaybackController.state.value
        // 没在朗读时先恢复成正常的菜单布局；朗读中整块底部菜单都让位给播放卡片
        if (!isTtsCardShowing(ttsState)) {
            binding?.settingBtnContainer?.isVisible = true
            binding?.settingSample?.isVisible = true
            binding?.settingDetail?.isVisible = false
            binding?.settingBottomContainer?.isVisible = true
            ttsCardHidingBottomMenu = false
        }
        // 菜单每次打开都按当前朗读状态重新摆一次播放卡片
        applyTtsPlayCardState(ttsState)
        refreshChapterProgress()
        updateBrightnessUi(globalConfig.readerBrightnessPercent.value ?: -1)
        updateBookDetailExpanded(false)
        refreshBookInfo()
    }

    private fun showPopupMenu(anchor: View) {
        if (settingPopupWindow?.isShowing == true) {
            settingPopupWindow?.dismiss()
            return
        }
        val popupAdapter = ReaderSettingPopupAdapter()
        val popupBinding = PopupReaderSettingMenuBinding.inflate(layoutInflater)
        popupBinding.recyclerView.layoutManager = LinearLayoutManager(requireContext())
        popupBinding.recyclerView.adapter = popupAdapter
        val popupItems = buildPopupItems(popupAdapter)
        popupAdapter.submitList(popupItems)


        val contentHeight = popupItems.size * 40.dp2Px + 12.dp2Px
        val popupWidth = maxOf(220.dp2Px, anchor.width)
        val popupHeight = minOf(contentHeight, (resources.displayMetrics.heightPixels * 0.5f).toInt())
        popupBinding.root.layoutParams = RecyclerView.LayoutParams(
            popupWidth,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        popupBinding.recyclerView.layoutParams = popupBinding.recyclerView.layoutParams.apply {
            width = popupWidth
            height = popupHeight
        }
        popupBinding.recyclerView.minimumHeight = popupHeight
        popupBinding.recyclerView.requestLayout()

        val popupWindow = PopupWindow(
            popupBinding.root,
            popupWidth,
            popupHeight,
            true,
        ).apply {
            isOutsideTouchable = true
            isFocusable = true
            setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
            elevation = 8.dp2Px.toFloat()
        }
        settingPopupWindow = popupWindow
        val xOff = anchor.width - popupWidth
        popupWindow.showAsDropDown(anchor, xOff, 8.dp2Px)
    }

    private fun buildPopupItems(adapter: ReaderSettingPopupAdapter): List<ReaderSettingPopupItem> {
        val jianFanMode = (globalConfig.readerJianFanMode.value ?: PageLoader.MODE_JIAN_FAN_OFF)
            .coerceIn(PageLoader.MODE_JIAN_FAN_OFF, PageLoader.MODE_FAN_TO_JIAN)
        val typesettingMode = (globalConfig.readerTypesettingMode.value ?: PageLoader.MODE_TYPESETTING_HORIZONTAL_LTR)
            .coerceIn(PageLoader.MODE_TYPESETTING_HORIZONTAL_LTR, PageLoader.MODE_TYPESETTING_VERTICAL_RTL)
        return listOf(
            ReaderSettingPopupItem.Detail(title = "简繁转换", value = arrayOf("关闭", "简体转繁体", "繁体转简体")[jianFanMode]) { item ->
                val options = arrayOf("关闭", "简体转繁体", "繁体转简体")
                val current = (globalConfig.readerJianFanMode.value ?: PageLoader.MODE_JIAN_FAN_OFF)
                    .coerceIn(PageLoader.MODE_JIAN_FAN_OFF, PageLoader.MODE_FAN_TO_JIAN)
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle("简繁转换")
                    .setSingleChoiceItems(options, current) { dialog, which ->
                        globalConfig.readerJianFanMode.postValue(which)
                        dialog.dismiss()
                        item.value = options[which]
                        adapter.notifyDataSetChanged()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            },
            ReaderSettingPopupItem.Detail(title = "文字排版", value = arrayOf("横排左起", "横排右起", "竖排左起", "竖排右起")[typesettingMode]) { item ->
                val options = arrayOf("横排左起", "横排右起", "竖排左起", "竖排右起")
                val current = (globalConfig.readerTypesettingMode.value ?: PageLoader.MODE_TYPESETTING_HORIZONTAL_LTR)
                    .coerceIn(PageLoader.MODE_TYPESETTING_HORIZONTAL_LTR, PageLoader.MODE_TYPESETTING_VERTICAL_RTL)
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle("文字排版")
                    .setSingleChoiceItems(options, current) { dialog, which ->
                        globalConfig.readerTypesettingMode.postValue(which)
                        dialog.dismiss()
                        item.value = options[which]
                        adapter.notifyDataSetChanged()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            },
            ReaderSettingPopupItem.Switch(title = "等宽字符", checked = globalConfig.readerTextGridAlign.value == true) { item, checked ->
                item.checked = checked
                globalConfig.readerTextGridAlign.postValue(checked)
            },
            ReaderSettingPopupItem.Switch(title = "全角转换", checked = globalConfig.readerFullWidthConvert.value == true) { item, checked ->
                item.checked = checked
                globalConfig.readerFullWidthConvert.postValue(checked)
            },
            ReaderSettingPopupItem.Action(title = "点击区域") {
                hide()
                if (parentFragmentManager.findFragmentByTag(ReaderClickAreaSettingDialogFragment.TAG) == null) {
                    ReaderClickAreaSettingDialogFragment().show(parentFragmentManager, ReaderClickAreaSettingDialogFragment.TAG)
                }
            },
            ReaderSettingPopupItem.Action(title = "净化替换") {
                hide()
                if (parentFragmentManager.findFragmentByTag(ReplacementRuleListDialogFragment.TAG) == null) {
                    val book = pageLoader.mCollBook
                    val chapter = pageLoader.curChapter
                    val defaultScope = book?.url?.toHttpUrlOrNull()?.topPrivateDomain()
                    val activeScopeText = listOf(
                        book?.title.orEmpty(),
                        book?.url.orEmpty(),
                        chapter?.link.orEmpty(),
                        chapter?.title.orEmpty(),
                    ).joinToString("\n")
                    ReplacementRuleListDialogFragment.newInstance(defaultScope = defaultScope, activeScopeText = activeScopeText)
                        .show(parentFragmentManager, ReplacementRuleListDialogFragment.TAG)
                }
            },
            ReaderSettingPopupItem.Switch(title = "音量键翻页", checked = globalConfig.readerVolumeKeyPageTurn.value == true) { item, checked ->
                item.checked = checked
                globalConfig.readerVolumeKeyPageTurn.postValue(checked)
            },
        )
    }

    private fun initTopBar() {
        binding?.topBarBack?.click(10) {
            activity?.finish()
        }
        binding?.topBarSettingsMore?.click(100) {
            showPopupMenu(it)
        }
        readerViewModel.book.observe(viewLifecycleOwner) {
            refreshBookInfo()
        }
        binding?.bookTitle?.click {
            updateBookDetailExpanded(binding?.bookDetail1?.isVisible != true)
        }
        binding?.bookDetail1?.click {
            updateBookDetailExpanded(false)
        }
        binding?.bookIntro?.click {
            updateBookDetailExpanded(false)
        }
        binding?.bookIntro?.setOnLongClickListener {
            val book = readerViewModel.book.value ?: return@setOnLongClickListener true
            if (parentFragmentManager.findFragmentByTag(BookIntroPickerDialogFragment.TAG) == null) {
                BookIntroPickerDialogFragment.newInstance(book.title, book.id)
                    .show(parentFragmentManager, BookIntroPickerDialogFragment.TAG)
            }
            true
        }
        binding?.originClickableArea?.click {
            val book = readerViewModel.book.value ?: return@click
            // 带上当前阅读页进度：章节序号 + 本页第一行文本，换源对比时据此在新源正文里定位
            val pageLine = runCatching {
                pageLoader.curPageList?.getOrNull(pageLoader.pagePos)
                    ?.lines?.firstOrNull { it.txt.isNotBlank() }?.txt.orEmpty()
            }.getOrDefault("")
            fragmentCreate<BookSourceListFragment>(
                BOOK_TITLE to book.title,
                CHAPTER_INDEX to pageLoader.chapterPos.toString(),
                PAGE_FIRST_LINE to pageLine,
            ).show(parentFragmentManager, "BookSourceListFragment")
            hide()
        }
        readerViewModel.contentError.observe(viewLifecycleOwner) {
            refreshBookInfo()
        }
        EventBus.observe(EventKey.BOOK_COVER_CHANGED, viewLifecycleOwner, Observer<String> {
            if (it == readerViewModel.book.value?.id) {
                lifecycleScope.launch {
                    val book = readerViewModel.book.value ?: return@launch
                    book.record = withIo {
                        DbFactory.db.readingRecordDao().getReadingRecordSync(book.title)
                    }
                    refreshBookInfo()
                }
            }
        })
        EventBus.observe(EventKey.BOOK_INTRO_CHANGED, viewLifecycleOwner, Observer<String> {
            if (it == readerViewModel.book.value?.id) {
                lifecycleScope.launch {
                    val book = readerViewModel.book.value ?: return@launch
                    book.record = withIo {
                        DbFactory.db.readingRecordDao().getReadingRecordSync(book.title)
                    }
                    refreshBookInfo()
                }
            }
        })
        binding?.bookCover?.setOnLongClickListener {
            val book = readerViewModel.book.value ?: return@setOnLongClickListener true
            if (parentFragmentManager.findFragmentByTag(BookCoverPickerDialogFragment.TAG) == null) {
                BookCoverPickerDialogFragment.newInstance(book.title, book.id)
                    .show(parentFragmentManager, BookCoverPickerDialogFragment.TAG)
            }
            true
        }
        binding?.root?.click {
            if (binding?.bookDetail1?.isVisible == true) {
                updateBookDetailExpanded(false)
            } else {
                hide()
            }
            true
        }
    }

    private fun updateBookDetailExpanded(expanded: Boolean) {
        binding?.bookDetail1?.isVisible = expanded
        binding?.bookDetail2?.isVisible = expanded
    }

    private fun initCacheChapter() {
        binding?.cacheChapter?.click(10) {
            val isCaching = readerViewModel.chapterCache.value == true
            if (isCaching) {
                showCacheProgressDialog()
            } else {
                showCacheConfigDialog { limit ->
                    readerViewModel.cacheChapterLimit = limit
                    EventBus.post(EventKey.CHAPTER_LIST_CAHE)
                }
            }
        }
        readerViewModel?.chapterCache?.observe(viewLifecycleOwner) {
            val accent = R.color.dn_colorAccent.color(requireContext())
            val normal = R.color.dn_text_color_black.color(requireContext())
            binding?.cacheChapter?.imageTintList = ColorStateList.valueOf(if (it == true) accent else normal)
        }
        readerViewModel.cachedRangeChanged.observe(viewLifecycleOwner) { refreshCacheBadge() }
    }

    /** 缓存图标圆环进度：从下一章起连续已缓存章数 / 剩余未读章数 */
    private fun refreshCacheBadge() {
        val total = pageLoader.chapterCategory?.size ?: 0
        val pos = pageLoader.chapterPos
        val cached = readerViewModel.cachedCountFrom(pos)
        val remaining = (total - pos - 1).coerceAtLeast(0)
        binding?.cacheChapterProgress?.apply {
            max = 100
            progress = if (remaining > 0) (cached * 100 / remaining).coerceIn(0, 100) else 0
            isVisible = remaining > 0
        }
    }

    /** 缓存进行中：展示进度、已缓存/待缓存章节，并可选择停止 */
    private fun showCacheProgressDialog() {
        val context = requireContext()
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val textColor = R.color.dn_text_color_black.color(context)
        val secondaryColor = R.color.dn_text_color_black_secondary.color(context)
        val accentColor = R.color.dn_color_primary.color(context)

        val summary = TextView(context).apply {
            textSize = 15f
            setTextColor(textColor)
            setPadding(0, 0, 0, dp(4))
        }
        val detail = TextView(context).apply {
            textSize = 13f
            setTextColor(secondaryColor)
        }
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(8))
            addView(summary)
            addView(detail)
        }

        fun render(p: CacheProgress?) {
            if (p == null) {
                summary.text = "缓存进度：准备中…"
                detail.text = ""
                return
            }
            summary.text = "缓存进度：${p.done}/${p.total}（失败 ${p.failed}）\n正在加载：${p.currentTitle ?: "—"}"
            detail.text = "已缓存：${p.skippedTitles.size + p.loadedTitles.size} 章　待缓存：${p.pendingTitles.size} 章"
        }
        render(readerViewModel.cacheProgress.value)

        val progressObserver = Observer<CacheProgress?> { render(it) }
        readerViewModel.cacheProgress.observe(viewLifecycleOwner, progressObserver)

        // 缓存状态变化时实时更新按钮：缓存中=「停止缓存/关闭」，完成=「知道了」(隐藏关闭)
        var dialogRef: androidx.appcompat.app.AlertDialog? = null
        fun updateButtons(caching: Boolean) {
            val d = dialogRef ?: return
            d.getButton(AlertDialog.BUTTON_POSITIVE)?.text = if (caching) "停止缓存" else "知道了"
            d.getButton(AlertDialog.BUTTON_NEGATIVE)?.isVisible = caching
        }
        val cacheStateObserver = Observer<Boolean?> { updateButtons(it == true) }

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle("章节缓存进度")
            .setView(container)
            .setPositiveButton("知道了") { _, _ ->
                // 点击时按实时状态判断：仍在缓存才发停止事件（只取消，不重启）
                if (readerViewModel.chapterCache.value == true) {
                    EventBus.post(EventKey.CHAPTER_LIST_CACHE_STOP)
                }
            }
            .setNegativeButton("关闭", null)
            .setCancelable(false)
            .setOnDismissListener {
                runCatching { readerViewModel.cacheProgress.removeObserver(progressObserver) }
                runCatching { readerViewModel.chapterCache.removeObserver(cacheStateObserver) }
                readerViewModel.cacheProgressDialogShowing = false
                readerViewModel.cacheProgressDialog = null
            }
            .show()
        dialogRef = dialog
        dialog.setCanceledOnTouchOutside(false)
        readerViewModel.cacheProgressDialogShowing = true
        readerViewModel.cacheProgressDialog = dialog
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(accentColor)
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(accentColor)
        readerViewModel.chapterCache.observe(viewLifecycleOwner, cacheStateObserver)
        updateButtons(readerViewModel.chapterCache.value == true)
    }

    /** 下载前弹出拟人配置，确认后保存配置并开始缓存；下次打开自动带入上次配置 */
    private fun showCacheConfigDialog(onStart: (limit: Int) -> Unit) {
        val context = requireContext()
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val textColor = R.color.dn_text_color_black.color(context)
        val accentColor = R.color.dn_color_primary.color(context)
        val boxBgColor = R.color.dn_background_card.color(context)

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(4))
        }
        fun stepperButton(text: String, onClick: () -> Unit) = TextView(context).apply {
            this.text = text
            textSize = 14f
            setTextColor(textColor)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(boxBgColor)
                setStroke(dp(1), accentColor)
                cornerRadius = dp(5).toFloat()
            }
            setOnClickListener { onClick() }
        }

        // 缓存章节数：默认上次选择，每次 ±50，最小 50（剩余不足 50 则为剩余数），上限剩余章节数
        val chapterCount = readerViewModel.chapterList.value?.size ?: 0
        val currentIndex = max(0, pageLoader.chapterPos)
        val remainingChapters = (chapterCount - currentIndex).coerceAtLeast(1)
        val minCount = minOf(50, remainingChapters)
        var selectedCount = globalConfig.cacheChapterCount.coerceIn(minCount, remainingChapters)

        val countRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        countRow.addView(TextView(context).apply {
            text = "缓存章节数(章)"
            textSize = 14f
            setTextColor(textColor)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val countValue = TextView(context).apply {
            text = selectedCount.toString()
            textSize = 14f
            setTextColor(textColor)
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(6))
        }
        countRow.addView(stepperButton("-50") {
            selectedCount = (selectedCount - 50).coerceIn(minCount, remainingChapters)
            countValue.text = selectedCount.toString()
        }, LinearLayout.LayoutParams(dp(52), dp(30)))
        countRow.addView(countValue, LinearLayout.LayoutParams(dp(56), ViewGroup.LayoutParams.WRAP_CONTENT))
        countRow.addView(stepperButton("+50") {
            selectedCount = (selectedCount + 50).coerceIn(minCount, remainingChapters)
            countValue.text = selectedCount.toString()
        }, LinearLayout.LayoutParams(dp(52), dp(30)))
        container.addView(countRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(8) })

        /** 与阅读器设置一致的「− 数值 +」步进行；数值可直接点击输入 */
        fun addStepperRow(
            label: String,
            initial: Int,
            step: Int,
            min: Int,
            max: Int,
        ): EditText {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(TextView(context).apply {
                text = label
                textSize = 14f
                setTextColor(textColor)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            val valueEdit = EditText(context).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                setText(initial.toString())
                textSize = 14f
                setTextColor(textColor)
                gravity = Gravity.CENTER
                background = null
                isSingleLine = true
                setPadding(0, dp(6), 0, dp(6))
            }
            fun applyDelta(delta: Int) {
                val current = valueEdit.text?.toString()?.toIntOrNull() ?: initial
                valueEdit.setText((current + delta).coerceIn(min, max).toString())
            }
            row.addView(stepperButton("-$step") { applyDelta(-step) }, LinearLayout.LayoutParams(dp(52), dp(30)))
            row.addView(valueEdit, LinearLayout.LayoutParams(dp(56), ViewGroup.LayoutParams.WRAP_CONTENT))
            row.addView(stepperButton("+$step") { applyDelta(step) }, LinearLayout.LayoutParams(dp(52), dp(30)))
            container.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(8) })
            return valueEdit
        }

        val etInterval = addStepperRow("章节间隔(毫秒)", globalConfig.cacheIntervalMs, 100, 0, 60_000)
        val etJitter = addStepperRow("随机抖动(毫秒)", globalConfig.cacheJitterMs, 100, 0, 60_000)
        val etRestChapters = addStepperRow("休息间隔(章)", globalConfig.cacheRestChapters, 1, 0, 1000)
        val etRestSeconds = addStepperRow("休息时长(秒)", globalConfig.cacheRestMs / 1000, 1, 0, 600)
        val etCooldownSeconds = addStepperRow("验证冷却(秒)", globalConfig.cacheVerifyCooldownMs / 1000, 5, 0, 3600)

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle("缓存章节")
            .setView(ScrollView(context).apply { addView(container) })
            .setPositiveButton("开始缓存") { _, _ ->
                fun readInt(edit: EditText, fallback: Int, min: Int, max: Int): Int =
                    edit.text?.toString()?.toIntOrNull()?.coerceIn(min, max) ?: fallback
                fun readSeconds(edit: EditText, fallback: Int, min: Int, max: Int): Int =
                    readInt(edit, fallback, min, max) * 1000
                globalConfig.cacheIntervalMs = readInt(etInterval, 800, 0, 60_000)
                globalConfig.cacheJitterMs = readInt(etJitter, 1200, 0, 60_000)
                globalConfig.cacheRestChapters = readInt(etRestChapters, 20, 0, 1000)
                globalConfig.cacheRestMs = readSeconds(etRestSeconds, 5, 0, 600)
                globalConfig.cacheVerifyCooldownMs = readSeconds(etCooldownSeconds, 30, 0, 3600)
                globalConfig.cacheChapterCount = selectedCount
                onStart(selectedCount)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(accentColor)
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(accentColor)
    }

    @SuppressLint("SetTextI18n")
    private fun refreshBookInfo() {
        val book = readerViewModel.book.value
        var bookTitle = book?.title?.ifBlank { "未知书籍" } ?: "未知书籍"
        bookTitle += colorText(">", R.color.colorPrimary.color(context))
        binding?.bookTitle?.text = bookTitle.htmlToSpanned()
        binding?.bookAuthor?.text = book?.author?.ifBlank { "佚名" } ?: "佚名"
        val chapterCount = book?.chapterList?.size ?: 0
        val readCount = (book?.record?.chapterIndex ?: 0) + 1
        val readChapter = book?.chapterList?.getOrNull(book.record?.chapterIndex ?: 0)
        binding?.bvUnread?.badgeCount = chapterCount - readCount + (if (book?.record?.isEnd == true) 0 else 1)
        binding?.bvUnread?.setHighlight(readChapter?.content?.firstOrNull()?.contentError != true)
        binding?.countChapter?.text = "共${chapterCount}章，已读${readCount}章，${chapterCount - readCount}章未读"
        binding?.lastChapter?.text = "最新：${book?.chapterList?.lastOrNull()?.title ?: "无"}"
        binding?.readChapter?.text = "已读：${readChapter?.title ?: "无"}"
        binding?.bookSource?.text = "${book?.bookSource?.name ?: "未知"}•共${book?.bookSourceCount ?: 0}个书源"
        val intro = (book?.record?.bookIntro ?: book?.intro).format(true)
        binding?.bookIntro?.text = "简介：\n${intro.ifBlank { "暂无简介" }}"
        binding?.bookCover?.glide(book?.record?.bookCover ?: book?.cover)
    }

    fun initScreenOrientationMode() {
        binding?.screenRotation?.click(10) {
            val options = arrayOf("跟随系统", "竖屏", "横屏", "横屏自动")
            val current = (globalConfig.readerOrientationMode.value ?: 0)
                .coerceIn(0, 3)
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("屏幕旋转")
                .setSingleChoiceItems(options, current) { dialog, which ->
                    globalConfig.readerOrientationMode.postValue(which)
                    dialog.dismiss()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun initSettings() {
        binding?.settings?.click(10) {
            // 在「设置详情面板」与「上一章/下一章」之间切换；
            // 朗读中那块区域是播放卡片，所以收起详情时不要把那两行显示回来
            if (binding?.settingDetail?.isVisible == true) {
                binding?.settingDetail?.isVisible = false
                binding?.settingSample?.isVisible = !isTtsCardShowing(TtsPlaybackController.state.value)
            } else {
                binding?.settingDetail?.isVisible = true
                binding?.settingSample?.isVisible = false
            }
        }
    }

    private fun initBrightnessSetting() {
        binding?.brightnessAuto?.click(10) {
            if (globalConfig.readerBrightnessPercent.value == -1) {
                globalConfig.readerBrightnessPercent.setValue(readSystemBrightnessPercent())
            } else {
                globalConfig.readerBrightnessPercent.setValue(-1)
            }
        }
        binding?.brightnessSeek?.setOnSeekBarChangeListener { _, progress, fromUser ->
            if (fromUser) {
                globalConfig.readerBrightnessPercent.setValue(progress.coerceIn(1, 255))
            }
        }
        globalConfig.readerBrightnessPercent.observe(viewLifecycleOwner) {
            updateBrightnessUi(it)
        }

        binding?.screenKeepOn?.click(10) {
            val keepOn = !(globalConfig.readerScreenKeepOn.value ?: false)
            globalConfig.readerScreenKeepOn.postValue(keepOn)
            toast(if (keepOn) "已开启阅读时屏幕常亮" else "已关闭阅读时屏幕常亮")
        }
        globalConfig.readerScreenKeepOn.observe(viewLifecycleOwner) {
            val accent = R.color.dn_colorAccent.color(requireContext())
            val normal = R.color.dn_text_color_black_secondary.color(requireContext())
            binding?.ivScreenKeepOn?.imageTintList = ColorStateList.valueOf(if (it) accent else normal)
        }
    }

    private fun updateBrightnessUi(percent: Int) {
        val useSystemBrightness = percent < 0
        val accent = R.color.dn_colorAccent.color(requireContext())
        val normal = R.color.dn_text_color_black.color(requireContext())
        binding?.ivBrightnessAuto?.imageTintList = ColorStateList.valueOf(if (useSystemBrightness) accent else normal)
        binding?.brightnessSeek?.progressTintList = ColorStateList.valueOf(if (useSystemBrightness) normal else accent)
        binding?.brightnessSeek?.thumbTintList = ColorStateList.valueOf(if (useSystemBrightness) normal else accent)
        val brightnessPercent = readSystemBrightnessPercent()
        binding?.brightnessSeek?.progress = (if (useSystemBrightness) brightnessPercent else percent).coerceIn(1, 255)
    }

    private fun readSystemBrightnessPercent(): Int {
        val context = this.context ?: return -1
        return runCatching {
            val brightness = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
            (brightness / 200f * 255f).coerceIn(1f, 255f).roundToInt()
        }.getOrElse { -1 }
    }

    private fun initBrowser() {
        binding?.browser?.click {
            EventBus.post(EventKey.BROWSER_OPEN)
        }
    }

    fun refreshChapterProgress() {
        binding?.chapterProgress?.max = pageLoader?.chapterCategory?.size ?: 0
        binding?.chapterProgress?.progress = (pageLoader?.chapterPos ?: 0) + 1
        refreshCacheBadge()
    }

    private fun initChapterList() {
        binding?.chapterLast?.click {
            pageLoader.skipPreChapter()
            refreshChapterProgress()
        }
        binding?.chapterNext?.click {
            pageLoader.skipNextChapter()
            refreshChapterProgress()
        }
        refreshChapterProgress()
        binding?.chapterList?.click {
            EventBus.post(EventKey.CHAPTER_LIST)
            hide()
        }
    }

    /**
     * 菜单里的朗读播放卡片：进度、播放控制、定时停止、朗读设置入口。
     * 只有「当前这本书」有朗读会话时才显示
     */
    private fun initTtsPlayCard() {
        val card = binding?.ttsPlayCard ?: return
        card.root.isVisible = false
        TtsPlaybackController.state.observe(viewLifecycleOwner) { state ->
            applyTtsPlayCardState(state)
        }
        card.ttsTimer.click(10) {
            if (parentFragmentManager.findFragmentByTag(TtsTimerDialogFragment.TAG) == null) {
                TtsTimerDialogFragment().show(parentFragmentManager, TtsTimerDialogFragment.TAG)
            }
        }
        card.ttsPrev.click(10) { TtsPlaybackController.prevChapter() }
        card.ttsToggle.click(10) { TtsPlaybackController.toggle() }
        card.ttsNext.click(10) { TtsPlaybackController.nextChapter() }
        card.ttsStop.click(10) { TtsPlaybackController.stop() }
    }

    /**
     * 刷新播放卡片：显示/隐藏、进度、按钮状态，以及底部两行的显隐
     */
    /** 当前是否有「本书」的朗读会话（有则播放卡片占住设置区域） */
    private fun isTtsCardShowing(state: TtsPlaybackState?): Boolean {
        val bookId = readerViewModel.book.value?.id
        return state != null && state.active && state.mode == TtsPlaybackMode.BOOK &&
                bookId != null && state.bookId == bookId
    }

    private fun applyTtsPlayCardState(state: TtsPlaybackState?) {
        val card = binding?.ttsPlayCard ?: return
        val showing = isTtsCardShowing(state)
        card.root.isVisible = showing
        // 朗读中：整块底部菜单让位给播放卡片（只保留右侧亮度条与顶部菜单）
        switchBottomMenu(showing)
        binding?.settingContainer?.let { container ->
            container.setPadding(
                container.paddingLeft,
                container.paddingTop,
                container.paddingRight,
                if (showing) bottomSystemInset else 0
            )
        }
        if (!showing || state == null) return
        card.ttsTitle.text = state.chapterTitle.ifBlank { "第${state.chapterIndex + 1}章" }
        card.ttsProgress.text = "${state.chapterProgressPercent}%"
        card.ttsProgressBar.progress = state.chapterProgressPercent
        card.ttsToggle.setImageResource(if (state.playing) R.drawable.ic_tts_pause else R.drawable.ic_tts_play)
        val remain = state.sleepTimerRemainingMinutes
        card.ttsTimerText.text = when {
            state.stopPendingAfterChapter -> "定时已到，本章读完后停止"
            remain > 0 -> "定时停止：$remain 分钟后" + if (state.stopAfterChapter) "（章节读完后退出）" else ""
            else -> "定时停止：关闭"
        }
    }

    /** 是否由播放卡片隐藏了底部菜单，避免和阅读器自己的显隐逻辑互相覆盖 */
    private var ttsCardHidingBottomMenu = false

    /** 底部系统栏（导航栏）避让高度 */
    private var bottomSystemInset = 0

    /**
     * 朗读中把整块底部菜单（中间按钮行、上一章/下一章行、设置详情、底部图标行）换成播放卡片；
     * 朗读结束后恢复原来的菜单布局
     */
    private fun switchBottomMenu(hide: Boolean) {
        if (hide) {
            ttsCardHidingBottomMenu = true
            binding?.settingBtnContainer?.isVisible = false
            binding?.settingSample?.isVisible = false
            binding?.settingDetail?.isVisible = false
            binding?.settingBottomContainer?.isVisible = false
            return
        }
        if (!ttsCardHidingBottomMenu) return
        ttsCardHidingBottomMenu = false
        binding?.settingBtnContainer?.isVisible = true
        binding?.settingSample?.isVisible = true
        binding?.settingDetail?.isVisible = false
        binding?.settingBottomContainer?.isVisible = true
    }

    private fun initSpeak() {
        // 朗读由前台服务持有，这里只看会话状态（暂停中同样算朗读中）
        TtsPlaybackController.state.observe(viewLifecycleOwner) { state ->
            val bookId = readerViewModel.book.value?.id
            val speaking = state.active && state.mode == TtsPlaybackMode.BOOK &&
                    bookId != null && state.bookId == bookId
            if (speaking) {
                binding?.speak?.imageTintList = ColorStateList.valueOf(R.color.dn_colorAccent.color(requireContext()))
            } else {
                binding?.speak?.imageTintList = ColorStateList.valueOf(R.color.dn_text_color_black.color(requireContext()))
            }
        }
        binding?.speak?.click {
            val bookId = readerViewModel.book.value?.id
            if (bookId != null && TtsPlaybackController.isActiveForBook(bookId)) {
                EventBus.post(EventKey.CHAPTER_SPEAK)
                return@click
            }
            // open TTS setting page where user can choose engine and trigger play
            if (parentFragmentManager.findFragmentByTag(SettingTtsDialogFragment.TAG) == null) {
                SettingTtsDialogFragment().show(parentFragmentManager, SettingTtsDialogFragment.TAG)
                hide()
            }
        }
    }

    private fun initChapterError() {
        binding?.chapterError?.click {
            EventBus.post(EventKey.CHAPTER_CONTENT_ERROR)
        }
    }

    private fun initChapterSync() {
        binding?.chapterSync?.click {
            EventBus.post(EventKey.CHAPTER_SYNC_FORCE)
        }
    }

    private fun initPageModel() {
        val views = listOf(
            binding!!.pageModelSimulation,
            binding!!.pageModelCover,
            binding!!.pageModelSlide,
            binding!!.pageModelNone,
            binding!!.pageModelScroll
        )
        val view = views[globalConfig.readerPageMode.value!!]
        setSelected(view, true)
        views.forEachIndexed { index, view ->
            view.click {
                if (index != globalConfig.readerPageMode.value!!) {
                    setSelected(views[globalConfig.readerPageMode.value!!], false)
                    setSelected(view, true)
                    globalConfig.readerPageMode.postValue(index)
                }
            }
        }

    }

    private fun setSelected(view: SuperTextView, isSelected: Boolean) {
        if (isSelected) {
            view.solid = R.color.dn_color_primary.color(requireContext())
            view.setTextColor(R.color.mdr_grey_100.color(requireContext()))
        } else {
            view.solid = R.color.dn_background.color(requireContext())
            view.setTextColor(R.color.dn_text_color_black.color(requireContext()))
        }
    }

    private fun initDayNight() {
        if (appEssentials.appDayNightMode == AppCompatDelegate.MODE_NIGHT_NO) {
            binding?.ivDayNight?.setImageResource(R.drawable.ic_theme_dark_24px)
        } else {
            binding?.ivDayNight?.setImageResource(R.drawable.ic_theme_light_24px)
        }
        binding?.dayNight?.click {
            when (appEssentials.appDayNightMode) {
                AppCompatDelegate.MODE_NIGHT_NO -> {
//                    day_night.setImageResource(R.drawable.ic_theme_light_24px)
                    appEssentials.appDayNightMode = AppCompatDelegate.MODE_NIGHT_YES
                    //切换成深色模式。阅读器样式自动调整为上一次的深色样式
                    globalConfig.readerPageStyle.setValue(globalConfig.lastDarkTheme.value!!)
                    AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
                }

                else -> {
//                    day_night.setImageResource(R.drawable.ic_theme_dark_24px)
                    appEssentials.appDayNightMode = AppCompatDelegate.MODE_NIGHT_NO
                    //切换成浅色模式。阅读器样式自动调整为上一次的浅色样式
                    globalConfig.readerPageStyle.setValue(globalConfig.lastLightTheme.value!!)
                    AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
                }
            }

        }
    }

    private fun initFontSize() {
        globalConfig.readerFontSize.observe(viewLifecycleOwner, Observer {
            binding?.fontText?.text = it.toString()
        })
        binding?.fontDecrease?.click(10) {
            globalConfig.readerFontSize.postValue(globalConfig.readerFontSize.value!! - 1)
        }
        binding?.fontIncrease?.click(10) {
            globalConfig.readerFontSize.postValue(globalConfig.readerFontSize.value!! + 1)
        }
    }

    private fun initLineSpacing() {
        globalConfig.readerLineSpacing.observe(viewLifecycleOwner, Observer {
            binding?.lineSpacingText?.text = "$it"
        })
        binding?.lineSpacingDecrease?.click(10) {
            globalConfig.readerLineSpacing.postValue(globalConfig.readerLineSpacing.value!! - 1)
        }
        binding?.lineSpacingIncrease?.click(10) {
            globalConfig.readerLineSpacing.postValue(globalConfig.readerLineSpacing.value!! + 1)
        }

        globalConfig.readerParaSpacing.observe(viewLifecycleOwner, Observer {
            binding?.paraSpacingText?.text = "$it"
        })
        binding?.paraSpacingDecrease?.click(10) {
            globalConfig.readerParaSpacing.postValue(globalConfig.readerParaSpacing.value!! - 1)
        }
        binding?.paraSpacingIncrease?.click(10) {
            globalConfig.readerParaSpacing.postValue(globalConfig.readerParaSpacing.value!! + 1)
        }

        globalConfig.readerLetterSpacing.observe(viewLifecycleOwner, Observer {
            binding?.letterSpacingText?.text = "$it"
        })
        binding?.letterSpacingDecrease?.click(10) {
            globalConfig.readerLetterSpacing.postValue(globalConfig.readerLetterSpacing.value!! - 1)
        }
        binding?.letterSpacingIncrease?.click(10) {
            globalConfig.readerLetterSpacing.postValue(globalConfig.readerLetterSpacing.value!! + 1)
        }
    }

    private fun initPageStyle() {
        binding?.pageStyleImport?.click {
            hide()
            DefaultPageStyleListFragment().show(parentFragmentManager, "DefaultPageStyleListFragment")
        }
        val adapter = PageStyleAdapter(this)
        adapter.itemLongClickListener = {
            val pageStyle = adapter.data[it]
            if (pageStyle is CustomPageStyle && binding?.pageStyleList?.scrollState == RecyclerView.SCROLL_STATE_IDLE) {
                hide()
                val isDeleteable = adapter.data.filter { it.isDark == pageStyle.isDark }.size > 1
                pageStyle.info.isDeleteable = isDeleteable
                CustomPageStyleFragment.newInstance(pageStyle.info)
                    .show(parentFragmentManager, "CustomPageStyleFragment")
            }
        }
        binding?.pageStyleList?.adapter = adapter
        var first = true
        PageStyle.styles.observe(viewLifecycleOwner) {
            adapter.data.clear()
            adapter.data.addAll(it)
            adapter.notifyDataSetChanged()
            if (first) {
                binding?.pageStyleList?.scrollToPosition(it.indexOfFirst { globalConfig.readerPageStyle.value!! == it.id })
                first = false
            }
        }
    }

    private fun initFontList() {
        initFontListData()
        binding?.fontList?.adapter = adapter
        binding?.fontImport?.click {
            //导入字体
            pickFontFile()
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun initFontListData() {
        globalConfig.readerFontFamily.observe(viewLifecycleOwner) {
            adapter.notifyDataSetChanged()
        }
        adapter.onLongClickListener = { fontInfo ->
            //长按删除自定义字体
            if (!fontInfo.isAsset) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle("删除字体")
                    .setMessage("确定删除字体“${fontInfo.name}”吗？")
                    .setPositiveButton("删除") { _, _ ->
                        val file = File(fontInfo.path!!)
                        if (file.exists()) {
                            file.delete()
                            initFontListData()
                            if (globalConfig.readerFontFamily.value == fontInfo) {
                                globalConfig.readerFontFamily.postValue(FontInfo.DEFAULT)
                            }
                        } else {
                            toast("字体文件不存在，无法删除:${fontInfo.name}")
                        }
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            } else {
                toast("内置字体无法删除:${fontInfo.name}")
            }

        }
        adapter.data = mutableListOf(
            FontInfo.DEFAULT,
            FontInfo("楷体", resId = R.font.fangzhengkaiti, isAsset = true)
        )
        val fontFiles = File(requireContext().filesDir, "font").listFiles()
        fontFiles?.forEach {
            if (it.isFile) {
                adapter.data.add(FontInfo(it.nameWithoutExtension, it.path))
            }
        }
        adapter.notifyDataSetChanged()
    }

    private fun pickFontFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
//            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/x-font-ttf", "application/x-font-otf"))
        }
        startActivityForResult(intent, REQUEST_CODE_PICK_FONT)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_CODE_PICK_FONT && resultCode == Activity.RESULT_OK) {
            val uri = data?.data
            if (uri != null) {
                showImportFontNameDialog(uri)
            }
        }
    }

    private fun showImportFontNameDialog(uri: Uri) {
        val sourceFileName = resolveFontSourceFileName(uri)
        val defaultFontName = sourceFileName.substringBeforeLast('.', sourceFileName)
            .ifBlank { "自定义字体" }
        val editText = EditText(requireContext()).apply {
            setText(defaultFontName)
            setSelection(text?.length ?: 0)
            hint = "字体名称"
            inputType = InputType.TYPE_CLASS_TEXT
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("设置字体名称")
            .setView(editText)
            .setPositiveButton("导入") { _, _ ->
                importFont(uri, editText.text?.toString())
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // 导入字体文件
    private fun importFont(uri: Uri, customFontName: String? = null) {
        try {
            Log.e("uri:$uri  uri.lastPathSegment:${uri.lastPathSegment}")
            val contentResolver = requireContext().contentResolver
            val sourceFileName = resolveFontSourceFileName(uri)
            val defaultFontName = sourceFileName.substringBeforeLast('.', sourceFileName)
                .ifBlank { "自定义字体" }
            val extension = sourceFileName.substringAfterLast('.', "")
                .takeIf { sourceFileName.contains('.') && it.isNotBlank() }
            val fontName = sanitizeFontName(
                customFontName
                    ?.trim()
                    ?.substringBeforeLast('.', customFontName.trim())
                    .takeUnless { it.isNullOrBlank() }
                    ?: defaultFontName
            )
            val targetFileName = if (extension != null) "$fontName.$extension" else fontName
            val fontFile = File(requireContext().filesDir, "font/$targetFileName")
            fontFile.parentFile?.mkdirs()
            if (fontFile.exists()) {
                fontFile.delete()
            }
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(fontFile).use { output ->
                    input.copyTo(output)
                }
            } ?: throw IllegalStateException("无法读取字体文件")
            Typeface.createFromFile(fontFile)
            // 现在你可以使用这个Typeface对象了
            initFontListData()
        } catch (e: Exception) {
            Log.e("导入字体失败:${e.message}", e)
            toast("导入字体失败:${e.message}")
        }
    }

    private fun resolveFontSourceFileName(uri: Uri): String {
        requireContext().contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) {
                cursor.getString(index)?.takeIf { it.isNotBlank() }?.let { return it }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "font.ttf"
    }

    private fun sanitizeFontName(name: String): String {
        return name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { "自定义字体" }
    }

    private fun hide() {
        settingPopupWindow?.dismiss()
        parentFragmentManager.beginTransaction().hide(this).commitAllowingStateLoss()
    }

    override fun onDestroyView() {
        settingPopupWindow?.dismiss()
        settingPopupWindow = null
        // 视图销毁后是新的一份布局，重置「隐藏了底部菜单」的标记
        ttsCardHidingBottomMenu = false
        binding = null
        super.onDestroyView()
    }

    sealed class ReaderSettingPopupItem {
        data class Action(
            val title: String,
            val onClick: (Action) -> Unit,
        ) : ReaderSettingPopupItem()

        data class Detail(
            val title: String,
            var value: String,
            val onClick: (Detail) -> Unit,
        ) : ReaderSettingPopupItem()

        data class Switch(
            val title: String,
            var checked: Boolean,
            val onCheckedChange: (Switch, Boolean) -> Unit,
        ) : ReaderSettingPopupItem()

    }

    class ReaderSettingPopupAdapter : RecyclerView.Adapter<ViewHolder>() {
        private val data = mutableListOf<ReaderSettingPopupItem>()

        fun submitList(items: List<ReaderSettingPopupItem>) {
            data.clear()
            data.addAll(items)
            notifyDataSetChanged()
        }

        override fun getItemViewType(position: Int): Int {
            return when (data[position]) {
                is ReaderSettingPopupItem.Action -> 0
                is ReaderSettingPopupItem.Detail -> 1
                is ReaderSettingPopupItem.Switch -> 2
            }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            return when (viewType) {
                2 -> SwitchViewHolder(
                    ItemReaderSettingPopupSwitchBinding.inflate(
                        LayoutInflater.from(parent.context),
                        parent,
                        false,
                    ),
                )

                1 -> DetailViewHolder(
                    ItemReaderSettingPopupDetailBinding.inflate(
                        LayoutInflater.from(parent.context),
                        parent,
                        false,
                    ),
                )

                else -> ActionViewHolder(
                    ItemReaderSettingPopupActionBinding.inflate(
                        LayoutInflater.from(parent.context),
                        parent,
                        false,
                    ),
                )
            }
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            when (val item = data[position]) {
                is ReaderSettingPopupItem.Action -> (holder as ActionViewHolder).bind(item)
                is ReaderSettingPopupItem.Detail -> (holder as DetailViewHolder).bind(item)
                is ReaderSettingPopupItem.Switch -> (holder as SwitchViewHolder).bind(item)
            }
        }

        override fun getItemCount(): Int = data.size

        class ActionViewHolder(
            private val binding: ItemReaderSettingPopupActionBinding,
        ) : ViewHolder(binding.root) {
            fun bind(item: ReaderSettingPopupItem.Action) {
                binding.title.text = item.title
                binding.root.setOnClickListener { item.onClick(item) }
            }
        }

        class DetailViewHolder(
            private val binding: ItemReaderSettingPopupDetailBinding,
        ) : ViewHolder(binding.root) {
            fun bind(item: ReaderSettingPopupItem.Detail) {
                binding.title.text = item.title
                binding.value.text = item.value
                binding.value.isVisible = item.value.isNotBlank()
                binding.root.setOnClickListener { item.onClick(item) }
            }
        }

        class SwitchViewHolder(
            private val binding: ItemReaderSettingPopupSwitchBinding,
        ) : ViewHolder(binding.root) {
            fun bind(item: ReaderSettingPopupItem.Switch) {
                binding.title.text = item.title
                binding.switchView.setOnCheckedChangeListener(null)
                binding.switchView.isChecked = item.checked
                binding.root.setOnClickListener {
                    binding.switchView.isChecked = !binding.switchView.isChecked
                }
                binding.switchView.setOnCheckedChangeListener { _, isChecked ->
                    item.onCheckedChange(item, isChecked)
                }
            }
        }
    }

    class FontAdapter : BaseAdapter<FontInfo>(R.layout.item_font) {
        var onLongClickListener: ((FontInfo) -> Unit)? = null
        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val binding = ItemFontBinding.bind(holder.itemView)
            holder.itemView.apply {
                val fontInfo = data[position]
                binding.fontText.text = fontInfo.name
                click {
                    globalConfig.readerFontFamily.postValue(fontInfo)
                }
                setOnLongClickListener {
                    onLongClickListener?.invoke(fontInfo)
                    true
                }

                if (globalConfig.readerFontFamily.value == fontInfo) {
                    binding.fontText.solid = R.color.dn_color_primary.color(context)
                    binding.fontText.setTextColor(R.color.mdr_grey_100.color(context))
                } else {
                    binding.fontText.solid = R.color.dn_background_dialog.color(context)
                    binding.fontText.setTextColor(R.color.dn_text_color_black.color(context))
                }
            }
        }
    }

    class PageStyleAdapter(val fragment: androidx.fragment.app.Fragment) : RecyclerView.Adapter<ViewHolder>() {

        val data = mutableListOf<PageStyle>()
        var itemLongClickListener: ((Int) -> Unit)? = null

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val image = holder.itemView.findViewById<CircleImageView>(R.id.image)
            val pageStyle = data[position]
            (image.tag as? Job)?.cancel()
            val drawable =
                pageStyle.getBackgroundSync(fragment.requireContext(), 42.dp2Px, 32.dp2Px)
            if (drawable != null) {
                image.setImageDrawable(drawable)
            } else {
                val job = fragment.lifecycleScope.launch {
                    val background = withIo {
                        pageStyle.getBackground(image.context, 42.dp2Px, 32.dp2Px)
                    }
                    image.setImageDrawable(background)
                }
                image.tag = job
            }

            if (globalConfig.readerPageStyle.value != pageStyle.id) {
                image.borderColor = R.color.dn_text_color_black_disable.color(image.context)
            } else {
                image.borderColor = R.color.dn_color_primary.color(image.context)
            }
            holder.itemView.click {
                notifyDataSetChanged()
                globalConfig.readerPageStyle.postValue(pageStyle.id)
                //记录浅色 深色样式 和深色样式
                if (pageStyle.isDark) {
                    globalConfig.lastDarkTheme.postValue(pageStyle.id)
                } else {
                    globalConfig.lastLightTheme.postValue(pageStyle.id)
                }
            }
            holder.itemView.setOnLongClickListener {
                itemLongClickListener?.invoke(position)
                true
            }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            return object : ViewHolder(
                LayoutInflater.from(parent.context)
                    .inflate(R.layout.reader_item_page_style, parent, false)
            ) {}
        }

        override fun getItemCount(): Int {
            return data.size
        }
    }

}
