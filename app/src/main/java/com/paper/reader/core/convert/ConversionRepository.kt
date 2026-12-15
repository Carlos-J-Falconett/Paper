package com.paper.reader.core.convert

import android.content.Context
import com.paper.reader.core.convert.book.ConversionException
import com.paper.reader.core.convert.book.PdfToEpubConverter
import com.paper.reader.core.domain.LibraryRepository
import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.storage.BookStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * Converts books on the device. For now that is PDF → EPUB, so a PDF novel can be read with
 * the reader's own font, size, spacing, margins and themes.
 *
 * Jobs run in [ConversionWorker] (WorkManager), one at a time, and keep going when the app is
 * in the background. The result is added to the library next to the original; the original
 * is kept.
 */
class ConversionRepository(
    private val context: Context,
    private val library: LibraryRepository,
    private val bookStorage: BookStorage
) {
    sealed interface State {
        data object Queued : State
        data class Running(val stage: PdfToEpubConverter.Stage, val done: Int, val total: Int) : State {
            val fraction: Float get() = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
        }
        data class Done(val resultChapterId: String, val summary: PdfToEpubConverter.Summary) : State
        data class Failed(val message: String) : State
    }

    data class Job(val sourceChapterId: String, val title: String, val state: State)

    private val _jobs = MutableStateFlow<Map<String, Job>>(emptyMap())

    /** Jobs by source chapter id, including finished ones from this session. */
    val jobs: StateFlow<Map<String, Job>> = _jobs.asStateFlow()

    private val _finished = MutableSharedFlow<Job>(extraBufferCapacity = 8)

    /** A job that just ended (done or failed), for a snackbar. */
    val finished: SharedFlow<Job> = _finished.asSharedFlow()

    private val oneAtATime = Mutex()

    fun canConvertToEpub(chapter: ChapterModel): Boolean = chapter.kind == ChapterKind.PDF

    fun isActive(chapterId: String): Boolean =
        _jobs.value[chapterId]?.state.let { it is State.Queued || it is State.Running }

    /** Queues a PDF → EPUB conversion. Does nothing when one for this chapter is already running. */
    fun enqueuePdfToEpub(chapter: ChapterModel) {
        if (!canConvertToEpub(chapter) || isActive(chapter.id)) return
        setState(chapter.id, chapter.title, State.Queued)
        ConversionWorker.enqueue(context, chapter.id)
    }

    fun cancel(chapterId: String) {
        ConversionWorker.cancel(context, chapterId)
        _jobs.update { it - chapterId }
    }

    /** Runs one conversion; called by [ConversionWorker]. Returns the new chapter, or null on failure. */
    internal suspend fun runPdfToEpub(
        chapterId: String,
        onProgress: (State.Running) -> Unit = {}
    ): ChapterModel? {
        val source = library.getChapter(chapterId)
        if (source == null) {
            _jobs.update { it - chapterId }
            return null
        }
        if (_jobs.value[chapterId] == null) setState(chapterId, source.title, State.Queued)
        return oneAtATime.withLock {
            val output = File(File(context.cacheDir, "conversions").apply { mkdirs() }, "$chapterId.epub")
            try {
                val pdf = bookStorage.resolvePrimaryFile(source)?.takeIf { it.isFile }
                    ?: throw ConversionException("The PDF file is missing. Download it again and retry.")
                val summary = PdfToEpubConverter(context).convert(pdf, output, title = source.title) { p ->
                    val running = State.Running(p.stage, p.done, p.total)
                    setState(chapterId, source.title, running)
                    onProgress(running)
                }
                val created = library.addGeneratedChapter(output, source.title, ChapterKind.EPUB, source)
                finish(Job(chapterId, source.title, State.Done(created.id, summary)))
                created
            } catch (e: CancellationException) {
                _jobs.update { it - chapterId }
                throw e
            } catch (e: ConversionException) {
                finish(Job(chapterId, source.title, State.Failed(e.message ?: "Conversion failed.")))
                null
            } catch (e: OutOfMemoryError) {
                finish(Job(chapterId, source.title, State.Failed("This PDF is too big to convert on this phone.")))
                null
            } catch (e: Exception) {
                finish(Job(chapterId, source.title, State.Failed("Conversion failed: ${e.message ?: e.javaClass.simpleName}")))
                null
            } finally {
                output.delete()
            }
        }
    }

    private fun setState(chapterId: String, title: String, state: State) {
        _jobs.update { it + (chapterId to Job(chapterId, title, state)) }
    }

    private fun finish(job: Job) {
        _jobs.update { it + (job.sourceChapterId to job) }
        _finished.tryEmit(job)
    }
}
