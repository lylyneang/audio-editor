package com.lyly.audioeditor;

import android.app.Activity;

import com.android.billingclient.api.AcknowledgePurchaseParams;
import com.android.billingclient.api.BillingClient;
import com.android.billingclient.api.BillingClientStateListener;
import com.android.billingclient.api.BillingFlowParams;
import com.android.billingclient.api.BillingResult;
import com.android.billingclient.api.ProductDetails;
import com.android.billingclient.api.Purchase;
import com.android.billingclient.api.PurchasesUpdatedListener;
import com.android.billingclient.api.QueryProductDetailsParams;
import com.android.billingclient.api.QueryPurchasesParams;

import java.util.ArrayList;
import java.util.List;

/**
 * Google Play Billing (v1.12): PRO subscription
 * AdsConfig.PRO_PRODUCT_ID ("pro_monthly", $2/month set in
 * Play Console). Grants PRO through the callback; the
 * caller stores it HMAC-locked. Restore = query active
 * subscriptions. The product must exist in Play Console
 * and the app must be installed from Play (or a licence
 * tester build) for purchases to work.
 */
public final class BillingManager implements PurchasesUpdatedListener {

    public interface Listener {
        /** Active PRO subscription owned (purchase or restore). */
        void onProOwned();
        /** Formatted price from Play, e.g. "$2.00". */
        void onPrice(String formattedPrice);
        /** Purchase/restore finished with nothing owned. */
        void onNothingOwned(boolean userCancelled);
        void onError();
    }

    private final Activity activity;
    private final Listener listener;
    private BillingClient client;
    private ProductDetails product;
    private boolean connecting;

    public BillingManager(Activity activity, Listener listener) {
        this.activity = activity;
        this.listener = listener;
    }

    public void start() {
        if (client != null && client.isReady()) {
            queryProduct();
            restore();
            return;
        }
        if (connecting) return;
        connecting = true;
        client = BillingClient.newBuilder(activity)
                .setListener(this)
                .enablePendingPurchases()
                .build();
        client.startConnection(new BillingClientStateListener() {
            @Override public void onBillingSetupFinished(BillingResult r) {
                connecting = false;
                if (r.getResponseCode() == BillingClient.BillingResponseCode.OK) {
                    queryProduct();
                    restore();
                }
            }
            @Override public void onBillingServiceDisconnected() {
                connecting = false;
            }
        });
    }

    private void queryProduct() {
        if (client == null || !client.isReady()) return;
        List<QueryProductDetailsParams.Product> list =
                new ArrayList<QueryProductDetailsParams.Product>();
        list.add(QueryProductDetailsParams.Product.newBuilder()
                .setProductId(AdsConfig.PRO_PRODUCT_ID)
                .setProductType(BillingClient.ProductType.SUBS)
                .build());
        client.queryProductDetailsAsync(
                QueryProductDetailsParams.newBuilder()
                        .setProductList(list).build(),
                (result, details) -> {
                    if (result.getResponseCode()
                            == BillingClient.BillingResponseCode.OK
                            && details != null && !details.isEmpty()) {
                        product = details.get(0);
                        String price = formattedPrice(product);
                        if (price != null) listener.onPrice(price);
                    }
                });
    }

    static String formattedPrice(ProductDetails pd) {
        try {
            List<ProductDetails.SubscriptionOfferDetails> offers =
                    pd.getSubscriptionOfferDetails();
            if (offers == null || offers.isEmpty()) return null;
            List<ProductDetails.PricingPhase> phases =
                    offers.get(0).getPricingPhases().getPricingPhaseList();
            if (phases == null || phases.isEmpty()) return null;
            // Last phase = regular recurring price.
            return phases.get(phases.size() - 1).getFormattedPrice();
        } catch (Exception e) {
            return null;
        }
    }

    /** Launch the Play purchase sheet for pro_monthly. */
    public void buy() {
        if (client == null || !client.isReady() || product == null) {
            start();
            listener.onError();
            return;
        }
        List<ProductDetails.SubscriptionOfferDetails> offers =
                product.getSubscriptionOfferDetails();
        if (offers == null || offers.isEmpty()) {
            listener.onError();
            return;
        }
        List<BillingFlowParams.ProductDetailsParams> params =
                new ArrayList<BillingFlowParams.ProductDetailsParams>();
        params.add(BillingFlowParams.ProductDetailsParams.newBuilder()
                .setProductDetails(product)
                .setOfferToken(offers.get(0).getOfferToken())
                .build());
        BillingResult r = client.launchBillingFlow(activity,
                BillingFlowParams.newBuilder()
                        .setProductDetailsParamsList(params).build());
        if (r.getResponseCode() != BillingClient.BillingResponseCode.OK) {
            listener.onError();
        }
    }

    /** Restore: active subscription -> PRO. */
    public void restore() {
        if (client == null || !client.isReady()) return;
        client.queryPurchasesAsync(
                QueryPurchasesParams.newBuilder()
                        .setProductType(BillingClient.ProductType.SUBS)
                        .build(),
                (result, purchases) -> {
                    if (result.getResponseCode()
                            != BillingClient.BillingResponseCode.OK) return;
                    boolean owned = handlePurchases(purchases);
                    if (!owned) listener.onNothingOwned(false);
                });
    }

    @Override
    public void onPurchasesUpdated(BillingResult result,
                                   List<Purchase> purchases) {
        int code = result.getResponseCode();
        if (code == BillingClient.BillingResponseCode.OK
                && purchases != null) {
            if (!handlePurchases(purchases)) {
                listener.onNothingOwned(false);
            }
        } else if (code
                == BillingClient.BillingResponseCode.USER_CANCELED) {
            listener.onNothingOwned(true);
        } else if (code
                == BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED) {
            restore();
        } else {
            listener.onError();
        }
    }

    /** Acknowledge + grant for a purchased pro_monthly. */
    private boolean handlePurchases(List<Purchase> purchases) {
        boolean owned = false;
        if (purchases == null) return false;
        for (Purchase p : purchases) {
            if (!p.getProducts().contains(AdsConfig.PRO_PRODUCT_ID)) continue;
            if (p.getPurchaseState() != Purchase.PurchaseState.PURCHASED) {
                continue;
            }
            owned = true;
            if (!p.isAcknowledged() && client != null) {
                client.acknowledgePurchase(
                        AcknowledgePurchaseParams.newBuilder()
                                .setPurchaseToken(p.getPurchaseToken())
                                .build(),
                        r -> { });
            }
        }
        if (owned) listener.onProOwned();
        return owned;
    }

    public void end() {
        if (client != null) {
            try { client.endConnection(); } catch (Exception ignored) { }
            client = null;
        }
    }
}
