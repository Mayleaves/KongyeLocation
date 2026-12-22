package com.lody.virtual.client.stub;

import android.app.Activity;
import android.content.Intent;
import android.os.IBinder;
import android.util.Log;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/** Identifies one already dispatched picker result. Never stores a grant. */
public final class MeetingShareReceipt {
    private final IBinder token;
    private final String id;
    private final Field data;

    public MeetingShareReceipt(IBinder token, Intent tagged) throws ReflectiveOperationException {
        this.token = token;
        id = tagged.getIdentifier();
        if (id == null) throw new IllegalArgumentException("Missing result identifier");
        data = Class.forName("android.app.ResultInfo").getField("mData");
    }

    // Resolve and exercise both halves before attempting early delivery.
    // If a ROM lacks these APIs, the normal system result is still pending.
    public Object prepare(String who, int code, Intent tagged) throws ReflectiveOperationException {
        Intent original = new Intent(tagged).setIdentifier(null);
        Object result = data.getDeclaringClass()
                .getConstructor(String.class, int.class, int.class, Intent.class)
                .newInstance(who, code, Activity.RESULT_OK, original);
        if (data.get(result) != original) throw new IllegalStateException("Unexpected result");
        return result;
    }

    public boolean belongsTo(IBinder activity) {
        return token == activity;
    }

    public List<?> withoutDuplicate(List<?> results) {
        if (results == null) return null;
        try {
            for (int i = 0; i < results.size(); i++) {
                Intent value = (Intent) data.get(results.get(i));
                if (value == null || !id.equals(value.getIdentifier())) continue;
                List<?> remaining = new ArrayList<>(results);
                remaining.remove(i);
                Log.i("KongyeShare", "Consumed deferred copy of picker result");
                return remaining;
            }
        } catch (IllegalAccessException | RuntimeException ignored) {
            // Unrelated platform result. Leave it intact.
        }
        return results;
    }
}
