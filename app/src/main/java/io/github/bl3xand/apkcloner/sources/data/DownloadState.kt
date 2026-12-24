package io.github.bl3xand.apkcloner.sources.data

/**
 * [progress] is 0..100, or -1 while installing. [speedBytesPerSec] is sampled by
 * [SourcesRepository.setDownload] from successive [receivedBytes] reports (null until two
 * usable samples, and while installing); [name] and [startedAtMs] are filled in there too,
 * so callers keep passing only what they know.
 */
data class DownloadState(
    val progress: Double,
    val receivedBytes: Long? = null,
    val totalBytes: Long? = null,
    val name: String? = null,
    val startedAtMs: Long = 0L,
    val speedBytesPerSec: Long? = null,
    val updatedAtMs: Long = 0L,
)
