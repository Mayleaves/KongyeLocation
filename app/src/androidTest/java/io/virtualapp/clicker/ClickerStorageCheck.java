package io.virtualapp.clicker;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.XmlResourceParser;
import android.os.Bundle;
import android.provider.Settings;

import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import io.virtualapp.R;

/**
 * Optional entry selected with -Pkongye.clickerStorageTests=true. Uses only a unique test-APK
 * preference namespace; never enables accessibility, opens an app, or dispatches taps.
 * Refuses a production target. Run only on a disposable Lab emulator.
 */
public final class ClickerStorageCheck extends Instrumentation {
    private int assertions;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        Context host = getTargetContext();
        Context test = host; // Target context avoids a null/broken test-APK context on this emulator image.
        String namespace = "clicker_check_" + UUID.randomUUID();
        int outcome = Activity.RESULT_CANCELED;
        try {
            check(host.getPackageName().endsWith(".debug") || host.getPackageName().endsWith(".lab"),
                    "Refusing a production target");
            persistence(test, namespace);
            pointMigration(test, namespace);
            pointParameters(test, namespace);
            malformedDocument(test, namespace);
            integrationIntents(host);
            serviceMetadata(host);
            boundedMetadataWorker();
            result.putString("stream", "PASS ClickerStorageCheck: " + assertions + " assertions passed\n");
            outcome = Activity.RESULT_OK;
        } catch (Throwable failure) {
            result.putString("stream", "ClickerStorageCheck failed: " + failure + "\n");
            result.putString("stack", android.util.Log.getStackTraceString(failure));
        } finally {
            test.deleteSharedPreferences(namespace);
        }
        finish(outcome, result);
    }

    private void persistence(Context context, String namespace) {
        ClickerStore store = new ClickerStore(context, namespace);
        check(!store.enabled(), "The module did not default to disabled");
        check(!store.hidden(), "Fresh controls were hidden before first opt-in");
        check(store.profiles().isEmpty(), "Fresh storage already contained plans");
        equal(ClickerAppearance.defaults(), store.appearance());
        ClickerProfile unchanged = store.current();
        ClickerAppearance appearance = new ClickerAppearance(ClickerAppearance.Surface.DARK, ClickerAppearance.Accent.BLUE);
        store.appearance(appearance);
        equal(appearance, new ClickerStore(context, namespace).appearance());
        equal(unchanged, store.current());
        check(store.profiles().isEmpty(), "Appearance created a click profile");
        equal(ClickerProfile.MIN_PRESS_MS, store.current().pressDurationMs);
        equal(ClickerProfile.MIN_INTERVAL_MS, store.current().intervalMs);
        equal(0, store.current().offsetRadiusPx);
        ClickerProfile first = ClickerProfile.defaults().withParameters(1, 1, 7, 0)
                .withPosition(420.5f, 900.25f, 1080, 2400, 0);
        store.current(first);
        ClickerProfile savedFirst = store.save("计划甲");
        ClickerProfile second = first.withParameters(250, 120, 0, 24).withPosition(620, 1400, 1080, 2400, 0);
        store.current(second);
        ClickerProfile savedSecond = store.save("计划乙");
        ClickerStore reopened = new ClickerStore(context, namespace);
        equal(2, reopened.profiles().size());
        equal(savedSecond, reopened.current());
        check(reopened.load(savedFirst.id), "A saved plan could not be loaded");
        equal(savedFirst, new ClickerStore(context, namespace).current());
        check(reopened.rename(savedFirst.id, "计划新名"), "A plan could not be renamed");
        equal("计划新名", reopened.current().name);
        equal(420.5f, reopened.current().x);
        equal(1, reopened.current().intervalMs);
        try {
            reopened.rename(savedFirst.id, "计划乙");
            throw new AssertionError("Duplicate names were accepted");
        } catch (IllegalArgumentException expected) { assertions++; }
        equal(2, reopened.profiles().size());
        check(reopened.delete(savedFirst.id), "A saved plan could not be deleted");
        equal(1, reopened.profiles().size());
        equal("", reopened.current().id);
        equal(first.x, reopened.current().x);
        equal(first.intervalMs, reopened.current().intervalMs);
        equal(250, ClickerProfile.defaults().withParameters(250, 120, 0, 24).pressDurationMs);
        check(!reopened.load(savedFirst.id), "A deleted plan could still be loaded");
        check(reopened.load(savedSecond.id), "Deleting one plan removed another plan");
        store.enabled(true);
        store.hidden(true);
        ClickerStore hidden = new ClickerStore(context, namespace);
        check(hidden.enabled() && hidden.hidden(), "Hide did not persist independently of enable");
        hidden.enabled(false);
        check(!hidden.enabled(), "Disable did not persist");
        hidden.enabled(true);
        check(!hidden.hidden(), "Fresh opt-in did not restore the controls preference");
        hidden.hidden(true);
        hidden.enabled(true);
        check(hidden.hidden(), "A redundant enable silently restored hidden controls");
        hidden.hidden(false);
        check(!new ClickerStore(context, namespace).hidden(), "Settings restoration did not persist");
        hidden.panel(40, 80, 1080, 2400, 0);
        equal(40, hidden.panel(1080, 2400, 0)[0]);
        check(hidden.panel(2400, 1080, 1) == null, "Rotation reused an off-screen controls position");
        // No session, target package, active window, or running bit is part of the document.
        String document = context.getSharedPreferences(namespace, Context.MODE_PRIVATE).getString("profiles", "");
        check(!document.contains("running") && !document.contains("windowId") && !document.contains("userId"),
                "Session state leaked into plan persistence");
    }

    private void pointMigration(Context context, String namespace) throws Exception {
        SharedPreferences preferences = context.getSharedPreferences(namespace, Context.MODE_PRIVATE);
        String intact = preferences.getString("profiles", "");
        JSONObject legacy = new JSONObject(intact).put("version", 1);
        legacy.getJSONObject("current").remove("points");
        org.json.JSONArray plans = legacy.getJSONArray("saved");
        for (int i = 0; i < plans.length(); i++) plans.getJSONObject(i).remove("points");
        check(preferences.edit().putString("profiles", legacy.toString()).commit(), "Could not write legacy fixture");
        ClickerStore store = new ClickerStore(context, namespace);
        ClickerProfile old = store.current();
        equal(1, old.points.size());
        equal(old.x, old.points.get(0).x);
        equal(1, old.pressDurationMs);
        equal(120, old.intervalMs);
        equal(24, old.offsetRadiusPx);
        equal(plans.length(), store.profiles().size());
        ClickerProfile multiple = old.withAddedPoint(800, 1800, 1080, 2400, 0);
        store.current(multiple);
        equal(multiple, new ClickerStore(context, namespace).current());
        equal(4, new JSONObject(preferences.getString("profiles", "")).getInt("version"));
        JSONObject malformed = new JSONObject(preferences.getString("profiles", ""));
        malformed.getJSONObject("current").getJSONArray("points").getJSONObject(1).put("x", -10);
        String broken = malformed.toString();
        check(preferences.edit().putString("profiles", broken).commit(), "Could not write malformed points");
        try { store.current(); throw new AssertionError("Invalid point was silently dropped"); }
        catch (IllegalStateException expected) { assertions++; }
        equal(broken, preferences.getString("profiles", ""));
        check(preferences.edit().putString("profiles", intact).commit(), "Could not restore original fixture");
    }


    private void pointParameters(Context context, String namespace) throws Exception {
        SharedPreferences preferences = context.getSharedPreferences(namespace, Context.MODE_PRIVATE);
        String original = preferences.getString("profiles", "");
        try {
            ClickerStore store = new ClickerStore(context, namespace);
            ClickerProfile base = ClickerProfile.defaults().withParameters(1, 100, 0, 0)
                    .withPosition(100, 200, 1080, 2400, 0)
                    .withAddedPoint(500, 600, 1080, 2400, 0);
            ClickerProfile configured = base.withPointParameters(0, 250, 120, 0)
                    .withPointParameters(1, 100, 300, 6).withClickCount(8);
            store.current(configured);
            ClickerProfile reopened = new ClickerStore(context, namespace).current();
            equal(8, reopened.clickCount);
            equal(1, reopened.pressDurationMs);
            equal(100, reopened.intervalMs);
            equal(0, reopened.offsetRadiusPx);
            equal(250, reopened.effectivePressDurationMs(reopened.points.get(0)));
            equal(120, reopened.effectiveIntervalMs(reopened.points.get(0)));
            equal(0, reopened.effectiveOffsetRadiusPx(reopened.points.get(0)));
            equal(100, reopened.effectivePressDurationMs(reopened.points.get(1)));
            equal(300, reopened.effectiveIntervalMs(reopened.points.get(1)));
            equal(6, reopened.effectiveOffsetRadiusPx(reopened.points.get(1)));
            check(reopened.points.get(0).hasOwnParameters() && reopened.points.get(1).hasOwnParameters(),
                    "Point overrides did not round-trip");
            equal(4, new JSONObject(preferences.getString("profiles", "")).getInt("version"));

            ClickerProfile moved = reopened.withPointPosition(1, 510, 610, 1080, 2400, 0);
            equal(100, moved.effectivePressDurationMs(moved.points.get(1)));
            equal(300, moved.effectiveIntervalMs(moved.points.get(1)));
            equal(6, moved.effectiveOffsetRadiusPx(moved.points.get(1)));
            ClickerProfile deleted = reopened.withoutPoint(0);
            equal(1, deleted.points.size());
            equal(100, deleted.effectivePressDurationMs(deleted.points.get(0)));
            equal(300, deleted.effectiveIntervalMs(deleted.points.get(0)));
            equal(6, deleted.effectiveOffsetRadiusPx(deleted.points.get(0)));

            ClickerProfile inherited = base.withParameters(200, 150, 8, 9)
                    .withPointParameters(0, 250, 120, 0);
            store.current(inherited);
            ClickerProfile readBack = new ClickerStore(context, namespace).current();
            equal(250, readBack.effectivePressDurationMs(readBack.points.get(0)));
            equal(200, readBack.effectivePressDurationMs(readBack.points.get(1)));
            equal(150, readBack.effectiveIntervalMs(readBack.points.get(1)));
            equal(9, readBack.effectiveOffsetRadiusPx(readBack.points.get(1)));
            check(!readBack.points.get(1).hasOwnParameters(), "Unset point gained own parameters");
            JSONObject encoded = new JSONObject(preferences.getString("profiles", ""));
            JSONObject encodedPoint0 = encoded.getJSONObject("current").getJSONArray("points").getJSONObject(0);
            JSONObject encodedPoint1 = encoded.getJSONObject("current").getJSONArray("points").getJSONObject(1);
            check(encodedPoint0.has("pressDurationMs") && encodedPoint0.has("intervalMs") && encodedPoint0.has("radiusPx"),
                    "Own point parameters were not encoded");
            check(!encodedPoint1.has("pressDurationMs") && !encodedPoint1.has("intervalMs") && !encodedPoint1.has("radiusPx"),
                    "Inherited point encoded unnecessary overrides");

            // Version 3 documents have no point overrides and preserve their global press/interval/radius.
            JSONObject v3 = new JSONObject(encoded.toString()).put("version", 3);
            JSONObject v3Current = v3.getJSONObject("current");
            v3Current.put("pressDurationMs", 170).put("intervalMs", 180).put("radiusPx", 7);
            removePointParameters(v3Current);
            for (int i = 0; i < v3.getJSONArray("saved").length(); i++) {
                JSONObject saved = v3.getJSONArray("saved").getJSONObject(i);
                removePointParameters(saved);
            }
            check(preferences.edit().putString("profiles", v3.toString()).commit(), "Could not write v3 fixture");
            ClickerProfile migrated3 = new ClickerStore(context, namespace).current();
            equal(2, migrated3.points.size());
            equal(170, migrated3.effectivePressDurationMs(migrated3.points.get(0)));
            equal(180, migrated3.effectiveIntervalMs(migrated3.points.get(1)));
            equal(7, migrated3.effectiveOffsetRadiusPx(migrated3.points.get(1)));
            check(!migrated3.points.get(0).hasOwnParameters() && !migrated3.points.get(1).hasOwnParameters(),
                    "v3 migration invented point overrides");

            // Version 2 documents had no per-profile press field; global press defaults to 1ms.
            JSONObject v2 = new JSONObject(v3.toString()).put("version", 2);
            v2.getJSONObject("current").remove("pressDurationMs");
            for (int i = 0; i < v2.getJSONArray("saved").length(); i++) {
                v2.getJSONArray("saved").getJSONObject(i).remove("pressDurationMs");
            }
            check(preferences.edit().putString("profiles", v2.toString()).commit(), "Could not write v2 fixture");
            ClickerProfile migrated2 = new ClickerStore(context, namespace).current();
            equal(1, migrated2.pressDurationMs);
            equal(180, migrated2.intervalMs);
            equal(7, migrated2.offsetRadiusPx);
            equal(1, migrated2.effectivePressDurationMs(migrated2.points.get(0)));

            // Invalid point overrides fail closed without replacing stored data.
            store.current(configured);
            JSONObject broken = new JSONObject(preferences.getString("profiles", ""));
            broken.getJSONObject("current").getJSONArray("points").getJSONObject(0).put("pressDurationMs", 0);
            String brokenText = broken.toString();
            check(preferences.edit().putString("profiles", brokenText).commit(), "Could not write malformed point override");
            try { store.current(); throw new AssertionError("Invalid point press duration was accepted"); }
            catch (IllegalStateException expected) { assertions++; }
            equal(brokenText, preferences.getString("profiles", ""));
        } finally {
            check(preferences.edit().putString("profiles", original).commit(), "Could not restore point fixture");
        }
    }

    private static void removePointParameters(JSONObject profile) throws Exception {
        org.json.JSONArray points = profile.getJSONArray("points");
        for (int i = 0; i < points.length(); i++) {
            JSONObject point = points.getJSONObject(i);
            point.remove("pressDurationMs");
            point.remove("intervalMs");
            point.remove("radiusPx");
        }
    }

    private void malformedDocument(Context context, String namespace) throws Exception {
        SharedPreferences preferences = context.getSharedPreferences(namespace, Context.MODE_PRIVATE);
        String valid = preferences.getString("profiles", "");
        JSONObject fractional = new JSONObject(valid);
        fractional.getJSONObject("current").put("intervalMs", 1.5);
        String invalid = fractional.toString();
        check(preferences.edit().putString("profiles", invalid).commit(), "Could not write the test fixture");
        ClickerStore store = new ClickerStore(context, namespace);
        try {
            store.current();
            throw new AssertionError("A fractional millisecond interval was truncated instead of rejected");
        } catch (IllegalStateException expected) { assertions++; }
        try {
            store.save("不可覆盖");
            throw new AssertionError("A malformed document was silently replaced");
        } catch (IllegalStateException expected) { assertions++; }
        equal(invalid, preferences.getString("profiles", ""));
        check(preferences.edit().putString("profiles", "{truncated").commit(), "Could not write the test fixture");
        try {
            store.profiles();
            throw new AssertionError("A truncated profile document was accepted");
        } catch (IllegalStateException expected) { assertions++; }
        equal("{truncated", preferences.getString("profiles", ""));
        check(preferences.edit().putString("profiles", valid).commit(), "Could not restore the test fixture");
        check(!store.profiles().isEmpty(), "Restoring the intact fixture did not restore plans");
    }

    private void boundedMetadataWorker() throws Exception {
        ThreadPoolExecutor worker = ClickerAccessibilityService.newMetadataWorker();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger obsoleteRuns = new AtomicInteger();
        AtomicInteger latestRuns = new AtomicInteger();
        AtomicInteger rejectedRuns = new AtomicInteger();
        try {
            Future<?> blocked = worker.submit(() -> {
                entered.countDown();
                // Model a Binder operation that does not return merely because Future.cancel
                // interrupts its thread. The wait blocks, rather than spinning.
                while (release.getCount() != 0) {
                    try { release.await(); }
                    catch (InterruptedException ignored) { }
                }
            });
            check(entered.await(2, TimeUnit.SECONDS), "The metadata worker did not start");
            check(blocked.cancel(true), "The old metadata Future was not cancelled");
            worker.purge();
            Future<?> obsolete = worker.submit(() -> { obsoleteRuns.incrementAndGet(); });
            equal(1, worker.getPoolSize());
            equal(1, worker.getQueue().size());
            try {
                worker.submit(() -> { rejectedRuns.incrementAndGet(); });
                throw new AssertionError("A full metadata queue accepted another task");
            } catch (RejectedExecutionException expected) { assertions++; }
            equal(0, rejectedRuns.get()); // In particular, never execute Binder work on the caller.
            check(obsolete.cancel(true), "The obsolete waiting request was not cancelled");
            worker.purge();
            equal(0, worker.getQueue().size());
            Future<?> latest = worker.submit(() -> { latestRuns.incrementAndGet(); });
            equal(1, worker.getQueue().size());
            equal(1, worker.getLargestPoolSize());
            release.countDown();
            latest.get(2, TimeUnit.SECONDS);
            equal(0, obsoleteRuns.get());
            equal(1, latestRuns.get());
            equal(1, worker.getLargestPoolSize());
            check(!worker.isShutdown(), "Successful metadata resolution closed the shared worker");
        } finally {
            release.countDown();
            worker.shutdownNow();
            check(worker.awaitTermination(2, TimeUnit.SECONDS), "Test metadata worker did not terminate");
        }
    }

    private void integrationIntents(Context host) throws Exception {
        Intent settings = ClickerController.settingsIntent(host);
        equal(host.getPackageName(), settings.getComponent().getPackageName());
        equal(ClickerSettingsActivity.class.getName(), settings.getComponent().getClassName());
        equal(Settings.ACTION_ACCESSIBILITY_SETTINGS, ClickerController.accessibilitySettingsIntent(host).getAction());
        Intent details = ClickerController.applicationDetailsIntent(host);
        equal(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, details.getAction());
        equal("package:" + host.getPackageName(), details.getData().toString());
        check(!settings.hasExtra("running") && !settings.hasExtra("userId"), "Settings Intent restored a target session");
        android.content.pm.PackageInfo client = host.getPackageManager().getPackageInfo(host.getPackageName(),
                android.content.pm.PackageManager.GET_PERMISSIONS | android.content.pm.PackageManager.GET_META_DATA);
        check(client.requestedPermissions != null && java.util.Arrays.asList(client.requestedPermissions)
                .contains("moe.shizuku.manager.permission.API_V23"), "Client was invisible to Shizuku Manager");
        check(client.applicationInfo.metaData != null && client.applicationInfo.metaData
                .getBoolean("moe.shizuku.client.V3_SUPPORT"), "Shizuku client support marker missing");
    }

    private void serviceMetadata(Context host) throws Exception {
        XmlResourceParser parser = host.getResources().getXml(R.xml.kongye_clicker_service);
        try {
            while (parser.next() != XmlPullParser.START_TAG) { }
            equal("accessibility-service", parser.getName());
            String android = "http://schemas.android.com/apk/res/android";
            equal("true", parser.getAttributeValue(android, "canPerformGestures"));
            equal("true", parser.getAttributeValue(android, "canRetrieveWindowContent"));
            check(parser.getAttributeValue(android, "settingsActivity") == null,
                    "A nonexported host Settings Activity was exposed through system metadata");
            check(parser.getAttributeValue(android, "packageNames") == null,
                    "Package filtering would hide foreign-window departure events");
        } finally { parser.close(); }
    }

    private void equal(Object expected, Object actual) {
        check(expected.equals(actual), "Expected " + expected + ", got " + actual);
    }

    private void check(boolean condition, String message) {
        assertions++;
        if (!condition) throw new AssertionError(message);
    }
}
