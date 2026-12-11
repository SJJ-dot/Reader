package com.sjianjun.reader.module.reader.activity

import android.app.Dialog
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sjianjun.coroutine.withIo
import com.sjianjun.coroutine.withMain
import com.sjianjun.reader.App
import com.sjianjun.reader.bean.Book
import com.sjianjun.reader.bean.Chapter
import com.sjianjun.reader.bean.ReadingRecord
import com.sjianjun.reader.repository.BookUseCase
import com.sjianjun.reader.repository.DbFactory
import com.sjianjun.reader.tts.v2.load.CacheProgress
import com.sjianjun.reader.tts.v2.load.NovelChapterLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import sjj.novel.view.reader.bean.BookRecordBean
import sjj.novel.view.reader.page.TxtChapter

class BookReaderViewModel : ViewModel() {
    val book = MutableLiveData<Book?>()
    val chapterList = MutableLiveData<List<Chapter>>()
    val chapterCache = MutableLiveData<Boolean>()
    /** 批量缓存进度；null 表示当前无缓存任务 */
    val cacheProgress = MutableLiveData<CacheProgress?>()
    /** 本地缓存状态变化信号：触发阅读页顶部状态行重绘 */
    val cachedRangeChanged = MutableLiveData<Unit>()
    /** 本次批量缓存的章节数上限（<=0 表示剩余全部），由缓存弹窗传入 */
    var cacheChapterLimit: Int = 0
    /** 缓存进度弹窗是否正在显示（用于返回键/触摸拦截优先关闭弹窗，避免误退阅读页） */
    var cacheProgressDialogShowing: Boolean = false
    /** 缓存进度弹窗实例，供 Activity 返回键主动关闭 */
    var cacheProgressDialog: Dialog? = null
    val contentError = MutableLiveData<Boolean>()

    private val bookDao get() = DbFactory.db.bookDao()
    private val chapterContentDao get() = DbFactory.db.chapterContentDao()
    private val readingRecordDao get() = DbFactory.db.readingRecordDao()
    private val chapterDao get() = DbFactory.db.chapterDao()
    private val bookSourceDao get() = DbFactory.db.bookSourceDao()

    /** 章节列表跟随 DB 的收集任务：重新 init（换书/换源）时取消上一个，避免叠加多个收集器 */
    private var chapterListCollectJob: Job? = null
    /** 已缓存章节状态收集任务：换书/换源时取消上一个 */
    private var cachedCountCollectJob: Job? = null
    /** 已缓存章节的链接集合，随内容表变化更新（IO 线程写、主线程读） */
    @Volatile
    private var cachedUrls: Set<String> = emptySet()

    suspend fun init(bookId: String): Book? = withIo {
        val book = bookDao.getBookById(bookId) ?: return@withIo null
        book.record = readingRecordDao.getReadingRecord(book.title).firstOrNull() ?: ReadingRecord(book.title)
        book.record?.bookId = book.id
        val chapterList = chapterDao.getChapterListByBookId(book.id).first()
        book.chapterList = chapterList
        book.bookSource = bookSourceDao.getBookSourceById(book.bookSourceId)
        book.bookSourceCount = bookDao.getBookBookSourceNum(book.title)
        withMain {
            this@BookReaderViewModel.book.value = book
            this@BookReaderViewModel.chapterList.value = chapterList
        }
        // 阅读页章节列表持续跟随 DB：增量更新/抽屉编辑后，内存不再停留于进页时的陈旧快照
        // （修复“应显示 97.5 却一直显示 98”——阅读页按陈旧 index→url 映射取章）
        chapterListCollectJob?.cancel()
        chapterListCollectJob = viewModelScope.launch(Dispatchers.IO) {
            chapterDao.getChapterListByBookId(book.id).collect { list ->
                withMain {
                    this@BookReaderViewModel.chapterList.value = list
                    this@BookReaderViewModel.book.value?.chapterList = list
                }
            }
        }
        // 本地已缓存章节链接跟随内容表：阅读加载/批量缓存写入后自动刷新顶部显示
        cachedCountCollectJob?.cancel()
        cachedCountCollectJob = viewModelScope.launch(Dispatchers.IO) {
            chapterContentDao.observeChapterCacheStatus(book.id).collect { statuses ->
                cachedUrls = statuses
                    .filter { it.validCount > 0 && it.errorCount == 0 }
                    .mapTo(HashSet()) { it.chapterUrl }
                withMain { cachedRangeChanged.value = Unit }
            }
        }
        return@withIo book
    }

    suspend fun maskChapterContentErr(chapter: Chapter, txtChapter: TxtChapter?) = withIo {
        if (chapter.content?.firstOrNull()?.contentError != false) {
            chapter.content?.firstOrNull()?.contentError = false
            txtChapter?.title = chapter.title
        } else {
            chapter.content?.firstOrNull()?.contentError = true
            txtChapter?.title = chapter.title + "(章节内容错误)"
        }
        chapter.content?.firstOrNull()?.let {
            //内容以章节链接为标识，写入前补齐，避免存成无法定位的脏数据
            it.chapterUrl = chapter.url
            chapterContentDao.insert(it)
        }
        contentError.postValue(true)
    }

    suspend fun reloadBookFromNet() {
        BookUseCase.reloadBookFromNet(this@BookReaderViewModel.book.value)
        this@BookReaderViewModel.chapterList.postValue(this@BookReaderViewModel.book.value?.chapterList ?: emptyList())
    }

    fun saveRecord(bean: BookRecordBean) {
        val record = book.value?.record ?: return
        if (bean.chapter != record.chapterIndex ||
            bean.pagePos != record.offest ||
            bean.isEnd != record.isEnd ||
            bean.scrollOffset != record.scrollOffset
        ) {
            viewModelScope.launch(Dispatchers.IO) {
                record.chapterIndex = bean.chapter
                record.offest = bean.pagePos
                record.isEnd = bean.isEnd
                record.scrollOffset = bean.scrollOffset
                record.updateTime = System.currentTimeMillis()
                readingRecordDao.insertReadingRecord(record)
            }
        }
    }

    /**
     * 加载 上一章 当前章 下一章（加载层负责去重/重试）
     *
     * @return 是否拿到可用内容
     */
    suspend fun getChapterContent(chapter: Chapter?, force: Int = 0): Boolean {
        chapter ?: return false
        return NovelChapterLoader.instance.loadChapter(chapter, force)
    }

    /**
     * 从当前章的下一章开始往后连续已缓存的章数（不含当前章），遇到第一章未缓存即停止。
     * 例如当前章 101、102~109 已缓存而 110 未缓存，返回 8。
     */
    fun cachedCountFrom(startIndex: Int): Int {
        val chapters = chapterList.value ?: return 0
        val urls = cachedUrls
        if (urls.isEmpty()) return 0
        var count = 0
        for (i in (startIndex + 1) until chapters.size) {
            if (chapters[i].url in urls) count++ else break
        }
        return count
    }
}