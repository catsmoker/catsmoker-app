package com.catsmoker.app.integrations.ads

import com.catsmoker.app.R

import android.app.Activity
import android.content.Context
import androidx.core.content.edit
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.catsmoker.app.system.ads.BillingAcknowledgementWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Play Store-variant ad-removal gateway (Google Play Billing).
 *
 * Owned entirely by Play's ad initialization and purchase settings; Full has no
 * billing repository stub. The product is the [RemoveAdsPolicy.PRODUCT_ID] non-consumable
 * one-time product: it is never consumed, and the ad-free entitlement is
 * granted only while Play reports it PURCHASED ([RemoveAdsPolicy]).
 *
 * Lifecycle (current Play Billing guidance, client-only app without backend):
 * query owned purchases on creation and when a banner resumes. Settings' [refresh]
 * also requests product details for the localized price. An ownership query can
 * restore a purchase after reinstall or clear a revoked purchase. Granted
 * purchases are acknowledged via [BillingClient.acknowledgePurchase] — Play
 * refunds unacknowledged purchases and revokes them. Pending, canceled,
 * failed and already-owned outcomes never grant anything on their own:
 * canceled is silent, pending shows a notice, already-owned re-queries.
 *
 * The last verified entitlement is cached in private prefs so a restart hides
 * ads immediately. A completed Play purchase event can grant entitlement;
 * only a current successful ownership query can clear it.
 * [AdManager.isEnabled] reads that same cache and ignores `ads_enabled`.
 */
@Singleton
class RemoveAdsRepository @Inject constructor(
    @ApplicationContext private val context: Context
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _isAdFree = MutableStateFlow(isEntitledCached())
    val isAdFree: StateFlow<Boolean> = _isAdFree.asStateFlow()

    private val _displayPrice = MutableStateFlow<String?>(null)
    val displayPrice: StateFlow<String?> = _displayPrice.asStateFlow()

    private val _isWorking = MutableStateFlow(false)
    val isWorking: StateFlow<Boolean> = _isWorking.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var billingClient: BillingClient? = null
    private var productDetails: ProductDetails? = null
    private var connectionInFlight = false
    private var loadPriceOnConnect = false
    private val ownershipQueries = RemoveAdsOwnershipQueries()
    /**
     * Last Play failure explaining why [productDetails] is null (setup non-OK,
     * product query non-OK, or OK-but-empty). Shown on the next
     * [launchPurchase] tap via `sys_remove_ads_failed` so a side-loaded build
     * (adb/Studio install, which always gets an empty product list) reports
     * the real cause instead of the generic `sys_billing_unavailable`.
     * Cleared on the first successful product query.
     */
    private var lastBillingError: String? = null

    private val purchasesListener =
        com.android.billingclient.api.PurchasesUpdatedListener { result, purchases ->
            when (result.responseCode) {
                BillingClient.BillingResponseCode.OK -> {
                    if (purchases != null) scope.launch {
                        handlePurchaseList(purchases, isOwnershipSnapshot = false)
                    }
                }
                BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> refresh()
                BillingClient.BillingResponseCode.USER_CANCELED -> {
                    // Silent: backing out of the Play sheet is not an error
                    // and, above all, is not ownership.
                }
                else -> emitMessage(
                    context.getString(R.string.sys_remove_ads_failed, result.debugMessage)
                )
            }
        }

    init {
        scope.launch { connect() }
    }

    /**
     * Re-checks the entitlement with Play (product price + owned purchases).
     * Called when Settings opens/resumes and after
     * already-owned outcomes, so a purchase made on another device or before
     * a reinstall is restored without paying again.
     */
    fun refresh() {
        refreshBilling(loadPrice = true)
    }

    internal fun refreshOwnership() {
        refreshBilling(loadPrice = false)
    }

    private fun refreshBilling(loadPrice: Boolean) {
        scope.launch {
            val client = billingClient
            if (client == null || !client.isReady) {
                connect(loadPrice)
                return@launch
            }
            if (loadPrice) queryProductDetails(client)
            queryPurchases(client)
        }
    }

    /**
     * Opens the Play purchase sheet for [RemoveAdsPolicy.PRODUCT_ID]. Returning
     * from this call grants nothing — ownership is decided only by the
     * purchases callback once Play reports PURCHASED.
     */
    fun launchPurchase(activity: Activity) {
        val details = productDetails
        if (details == null) {
            // Prefer the stored Play cause (side-load/empty product list, setup
            // failure, query failure) over the generic "check connection" text
            // so testers learn the install must come from Play, not adb.
            val cause = lastBillingError
            emitMessage(
                if (cause != null) context.getString(R.string.sys_remove_ads_failed, cause)
                else context.getString(R.string.sys_billing_unavailable)
            )
            refresh()
            return
        }
        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(
                listOf(
                    BillingFlowParams.ProductDetailsParams.newBuilder()
                        .setProductDetails(details)
                        .build()
                )
            )
            .build()
        val result = ensureClient().launchBillingFlow(activity, params)
        if (result.responseCode == BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED) {
            refresh()
        } else if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            emitMessage(context.getString(R.string.sys_remove_ads_failed, result.debugMessage))
        }
    }

    private fun prefs() = context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)

    private fun isEntitledCached(): Boolean =
        context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
            .getBoolean(RemoveAdsPolicy.ENTITLED_PREF_KEY, false)

    private fun setEntitled(entitled: Boolean) {
        prefs().edit { putBoolean(RemoveAdsPolicy.ENTITLED_PREF_KEY, entitled) }
        _isAdFree.value = entitled
    }

    private fun emitMessage(text: String) {
        _messages.tryEmit(text)
    }

    private fun ensureClient(): BillingClient {
        billingClient?.let { return it }
        val client = BillingClient.newBuilder(context)
            .setListener(purchasesListener)
            .enablePendingPurchases(
                PendingPurchasesParams.newBuilder().enableOneTimeProducts().build()
            )
            .build()
        billingClient = client
        return client
    }

    private fun connect(loadPrice: Boolean = false) {
        val client = ensureClient()
        if (client.isReady) {
            if (loadPrice) queryProductDetails(client)
            queryPurchases(client)
            return
        }
        loadPriceOnConnect = loadPriceOnConnect || loadPrice
        if (connectionInFlight) return
        connectionInFlight = true
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                scope.launch { handleBillingSetup(result, client) }
            }

            override fun onBillingServiceDisconnected() {
                scope.launch {
                    connectionInFlight = false
                    ownershipQueries.invalidate()
                }
                // The next refresh reconnects.
            }
        })
    }

    private fun handleBillingSetup(result: BillingResult, client: BillingClient) {
        connectionInFlight = false
        val loadPrice = loadPriceOnConnect
        loadPriceOnConnect = false
        if (result.responseCode == BillingClient.BillingResponseCode.OK) {
            if (loadPrice) queryProductDetails(client)
            queryPurchases(client)
        } else {
            // The next purchase tap surfaces the error without toasting on every resume.
            lastBillingError = "Billing setup ${result.responseCode}: ${result.debugMessage}"
            _isWorking.value = false
        }
    }

    private fun queryProductDetails(client: BillingClient) {
        _isWorking.value = true
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(
                listOf(
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(RemoveAdsPolicy.PRODUCT_ID)
                        .setProductType(BillingClient.ProductType.INAPP)
                        .build()
                )
            )
            .build()
        client.queryProductDetailsAsync(params) { result, details ->
            _isWorking.value = false
            if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                val match = details.productDetailsList
                    .firstOrNull { it.productId == RemoveAdsPolicy.PRODUCT_ID }
                productDetails = match
                _displayPrice.value = match?.oneTimePurchaseOfferDetails?.formattedPrice
                lastBillingError = if (match != null) {
                    null
                } else {
                    // OK + empty is the classic side-loaded symptom: Play has
                    // no product for THIS install (adb/Studio APK instead of a
                    // Play-track install, wrong package/signature, product not
                    // yet propagated, or tester/country mismatch).
                    "Product ${RemoveAdsPolicy.PRODUCT_ID} not found for this install " +
                        "(check Play-track install, tester opt-in, propagation)"
                }
            } else {
                // Stored for the next tap; silent here to avoid a toast on
                // every Settings open while offline or Play is down.
                productDetails = null
                _displayPrice.value = null
                lastBillingError =
                    "Product query ${result.responseCode}: ${result.debugMessage}"
            }
        }
    }

    private fun queryPurchases(client: BillingClient) {
        val request = ownershipQueries.begin() ?: return
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.INAPP)
            .build()
        client.queryPurchasesAsync(params) { result, purchases ->
            scope.launch {
                if (ownershipQueries.finish(request) && result.responseCode == BillingClient.BillingResponseCode.OK) {
                    handlePurchaseList(purchases, isOwnershipSnapshot = true)
                }
            }
            // Any other outcome (offline, service down) keeps the last verified
            // cache: only a successful query may change the entitlement, and a
            // failed check must never hide ads that were never paid for —
            // which the cache already reflects.
        }
    }

    private fun handlePurchaseList(purchases: List<Purchase>, isOwnershipSnapshot: Boolean) {
        val removeAds = purchases.filter { RemoveAdsPolicy.PRODUCT_ID in it.products }
        val purchased = removeAds.firstOrNull {
            RemoveAdsPolicy.grantsEntitlement(it.products, it.verifiedState())
        }
        if (purchased == null && removeAds.any { it.purchaseState == Purchase.PurchaseState.PENDING }) {
            emitMessage(context.getString(R.string.sys_remove_ads_pending))
        }
        val entitled = RemoveAdsPolicy.entitlementUpdate(purchased != null, isOwnershipSnapshot) ?: return
        if (!isOwnershipSnapshot) ownershipQueries.invalidate()
        setEntitled(entitled)
        if (purchased != null && RemoveAdsPolicy.needsAcknowledgement(entitled, purchased.isAcknowledged)) {
            acknowledge(purchased)
        }
    }

    private fun Purchase.verifiedState() = when (purchaseState) {
        Purchase.PurchaseState.PURCHASED -> RemoveAdsPolicy.VerifiedState.PURCHASED
        Purchase.PurchaseState.PENDING -> RemoveAdsPolicy.VerifiedState.PENDING
        else -> RemoveAdsPolicy.VerifiedState.UNSPECIFIED
    }

    private fun acknowledge(purchase: Purchase) {
        // Queue before the immediate attempt so process death or a missed callback cannot
        // make acknowledgement depend on the user reopening Settings.
        BillingAcknowledgementWorker.enqueue(context, purchase.purchaseToken)
        val params = AcknowledgePurchaseParams.newBuilder()
            .setPurchaseToken(purchase.purchaseToken)
            .build()
        billingClient?.acknowledgePurchase(params) { result ->
            if (result.responseCode == BillingClient.BillingResponseCode.ITEM_NOT_OWNED) {
                scope.launch { billingClient?.let(::queryPurchases) }
            }
            if (BillingAcknowledgementPolicy.shouldRetry(result.responseCode)) {
                BillingAcknowledgementWorker.enqueue(context, purchase.purchaseToken)
            }
        }
    }
}
