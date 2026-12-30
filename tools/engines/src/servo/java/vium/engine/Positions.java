package vium.engine;

import android.content.Context;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Handler;
import android.os.Looper;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.function.BiConsumer;
import org.json.JSONArray;

final class Positions implements LocationListener {
    private final LocationManager manager;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final HashMap<Integer,Boolean> requests = new HashMap<>();
    private final BiConsumer<Integer,Object> reply;
    private boolean listening;

    Positions(Context context,BiConsumer<Integer,Object> reply) {
        manager = context.getSystemService(LocationManager.class);
        this.reply = reply;
    }

    void request(int id,boolean watch) {
        requests.put(id,watch);
        if (manager != null && !listening) {
            try {
                for (String name : manager.getProviders(true)) {
                    if (name.equals(LocationManager.PASSIVE_PROVIDER)) continue;
                    manager.requestLocationUpdates(name,1000,1,this,Looper.getMainLooper());
                    listening = true;
                }
            } catch (SecurityException | IllegalArgumentException ignored) {}
        }
        if (!listening) cancel(id,true);
        else if (!watch) handler.postDelayed(() -> cancel(id,true),15000);
    }

    void cancel(int id,boolean notify) {
        if (requests.remove(id) != null && notify) reply.accept(id,null);
        if (requests.isEmpty() && listening) {
            manager.removeUpdates(this);
            listening = false;
        }
    }

    void stop() {
        handler.removeCallbacksAndMessages(null);
        for (int id : new ArrayList<>(requests.keySet())) cancel(id,true);
    }

    @Override public void onLocationChanged(Location value) {
        var data = new JSONArray(java.util.List.of(value.getLatitude(),value.getLongitude(),value.getAccuracy()));
        for (int id : new ArrayList<>(requests.keySet())) {
            reply.accept(id,data);
            if (!Boolean.TRUE.equals(requests.get(id))) cancel(id,false);
        }
    }
}
