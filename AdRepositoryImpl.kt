package com.mytok.app.data.repository

import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.mytok.app.data.remote.*
import com.mytok.app.domain.model.Ad
import com.mytok.app.domain.repository.AdRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AdRepositoryImpl @Inject constructor(
    private val db: FirebaseFirestore,
) : AdRepository {

    /** Ad::where('is_active', true)->get() */
    override suspend fun getActiveAds(): List<Ad> = try {
        db.collection(Col.ADS).whereEqualTo("isActive", true).get().await().documents.map { it.toAd() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyList() // a failing ad request must never break the feed
    }

    /** AdTrackingController@impression - fire-and-forget increment. */
    override suspend fun trackImpression(adId: String) {
        db.collection(Col.ADS).document(adId).update("impressions", FieldValue.increment(1))
    }

    /** AdTrackingController@click - the redirect itself happens in the UI. */
    override suspend fun trackClick(adId: String) {
        db.collection(Col.ADS).document(adId).update("clicks", FieldValue.increment(1))
    }
}
