package com.cardlab.android
import org.junit.Test
import org.junit.Assert.*
class PlaylistPipelineTest {
 @Test fun preservesDuplicatesAndOrder(){
  val a=ImportedTrack("A",listOf("Artist"),1000)
  val b=ImportedTrack("B",emptyList(),null)
  val review=PlaylistReview.from(ImportedPlaylist("Mix",listOf(a,b,a)))
  assertEquals(listOf(a,b,a),review.rows.map{it.track})
  assertFalse(review.ready)
  val audio=AudioCandidate("A",a.artists,1000,AudioOrigin.LOCAL_FILE,"content://example/a")
  val done=review.copy(rows=listOf(review.rows[0].select(audio).approve(),review.rows[1].skip(),review.rows[2].select(audio).approve()))
  assertTrue(done.ready);assertEquals(listOf(audio,audio),done.approvedAudio())
 }
 @Test(expected=IllegalArgumentException::class) fun cannotApproveWithoutAudio(){TrackReview(ImportedTrack("A",emptyList(),null)).approve()}
}
