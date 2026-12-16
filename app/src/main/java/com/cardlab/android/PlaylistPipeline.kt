package com.cardlab.android

/** Metadata snapshot only; no streaming-service audio retrieval. */
data class ImportedTrack(val title:String,val artists:List<String>,val durationMs:Long?,val sourceId:String?=null,
    val album:String?=null,val isrc:String?=null,val composer:String?=null,val explicit:Boolean?=null,val reviewArtworkUrl:String?=null){
    init {require(title.isNotBlank());require(durationMs==null || durationMs>=0)}
}
data class ImportedPlaylist(val title:String,val tracks:List<ImportedTrack>,val artwork:String?=null)
enum class AudioOrigin { LOCAL_FILE, AUTHORIZED_DOWNLOAD }
data class RecordingProvenance(val source: String, val permission: String, val page: String? = null, val licenseUrl: String? = null)
data class AudioCandidate(val title:String,val artists:List<String>,val durationMs:Long?,val origin:AudioOrigin,val reference:String,
    val album:String?=null,val isrc:String?=null,val composer:String?=null,val provenance:RecordingProvenance?=null,
    val fileTitle:String?=null)
enum class ReviewDecision { UNREVIEWED, APPROVED, SKIPPED }
data class TrackReview(val track:ImportedTrack,val candidate:AudioCandidate?=null,val decision:ReviewDecision=ReviewDecision.UNREVIEWED, val videoLink:String?=null,
    val videoLookup:PublicVideoLookup?=null,val videoEdited:Boolean=false){
    init {require(decision!=ReviewDecision.APPROVED || candidate!=null)}
    fun select(value:AudioCandidate)=copy(candidate=value,decision=ReviewDecision.UNREVIEWED)
    fun approve()=copy(decision=ReviewDecision.APPROVED)
    fun skip()=copy(decision=ReviewDecision.SKIPPED)
}
data class PlaylistReview(val title:String,val rows:List<TrackReview>){
    val ready get()=rows.any{it.decision==ReviewDecision.APPROVED} && rows.none{it.decision==ReviewDecision.UNREVIEWED}
    fun approvedAudio():List<AudioCandidate>{check(ready);return rows.filter{it.decision==ReviewDecision.APPROVED}.map{requireNotNull(it.candidate)}}
    companion object {fun from(playlist:ImportedPlaylist)=PlaylistReview(playlist.title,playlist.tracks.map{TrackReview(it)})}
}

internal fun localPlaylistReview(recordings: List<AudioCandidate>): PlaylistReview {
    require(recordings.isNotEmpty())
    return PlaylistReview("Local recordings", recordings.map { candidate ->
        require(candidate.origin == AudioOrigin.LOCAL_FILE)
        TrackReview(ImportedTrack(candidate.title, candidate.artists, candidate.durationMs), candidate)
    })
}
