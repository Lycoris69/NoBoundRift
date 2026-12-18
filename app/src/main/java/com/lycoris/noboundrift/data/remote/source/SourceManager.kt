package com.lycoris.noboundrift.data.remote.source

import com.lycoris.noboundrift.BuildConfig
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Central registry of all [Source] implementations. The ViewModel and repository
 * look up sources by [id] — adding a new source is as simple as adding it to the
 * injected constructor's list.
 *
 * Releases can gate sources off (`-PdisabledSources=3,9`): a disabled source is hidden from
 * every picker and cross-source search, but [getSource] still resolves it so library entries
 * and downloads that point at it keep working.
 */
@Singleton
class SourceManager internal constructor(allSources: List<Source>, disabledCsv: String) {

    @Inject constructor(
        mangaReadSource: MangaReadSource,
        manhwazSource: ManhwazSource,
        asuraScanSource: AsuraScanSource,
        mangaDexSource: MangaDexSource,
        manhuaTopSource: ManhuaTopSource,
        mgekoSource: MgekoSource,
        mangaKatanaSource: MangaKatanaSource,
        manhwaTopSource: ManhwaTopSource,
        freeWebNovelSource: FreeWebNovelSource,
    ) : this(
        listOf(
            mangaReadSource,
            manhwazSource,
            asuraScanSource,
            mangaDexSource,
            manhuaTopSource,
            mgekoSource,
            mangaKatanaSource,
            manhwaTopSource,
            freeWebNovelSource,
        ),
        BuildConfig.DISABLED_SOURCES,
    )

    private val sources: Map<Long, Source> = allSources.associateBy { it.id }

    private val disabledIds: Set<Long> =
        disabledCsv.split(',').mapNotNull { it.trim().toLongOrNull() }.toSet()

    /**
     * Returns the [Source] with the given [id] (disabled or not), or throws
     * [IllegalArgumentException] if no such source is registered.
     */
    fun getSource(id: Long): Source =
        sources[id] ?: throw IllegalArgumentException(
            "No source registered with id=$id. Available: ${sources.keys}"
        )

    /** Returns the enabled sources, suitable for pickers and cross-source search. */
    fun getAllSources(): List<Source> = sources.values.filterNot { isDisabled(it.id) }

    /** Returns the sources gated off in this build, for "unreachable" messaging. */
    fun getUnreachableSources(): List<Source> = sources.values.filter { isDisabled(it.id) }

    fun isDisabled(id: Long): Boolean = id in disabledIds

    /** [preferred] if it is enabled, otherwise the first enabled source. */
    fun resolveSourceId(preferred: Long): Long =
        if (!isDisabled(preferred)) preferred else getAllSources().firstOrNull()?.id ?: preferred
}
