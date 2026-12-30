package vium.engine;

import android.app.Activity;
import android.os.Bundle;
import android.os.ResultReceiver;

public final class PermissionActivity extends Activity {
    private ResultReceiver callback;
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        callback = getIntent().getParcelableExtra("callback");
        String[] names = getIntent().getStringArrayExtra("permissions");
        if (callback == null || names == null || names.length == 0) { finish(); return; }
        for (String name : names) {
            if (!java.util.Set.of(android.Manifest.permission.ACCESS_COARSE_LOCATION,
                    android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.CAMERA,
                    android.Manifest.permission.RECORD_AUDIO).contains(name)) {
                finish();
                return;
            }
        }
        if (state == null) requestPermissions(names,1);
    }
    @Override public void onRequestPermissionsResult(int id, String[] names, int[] results) {
        super.onRequestPermissionsResult(id,names,results);
        boolean granted = results.length > 0;
        for (int i = 0; i < results.length; i++) {
            if (!android.Manifest.permission.ACCESS_FINE_LOCATION.equals(names[i]) && results[i] != 0) granted = false;
        }
        if (callback != null) callback.send(granted ? 1 : 0,null);
        callback = null;
        finish();
    }
    @Override protected void onDestroy() {
        if (isFinishing() && callback != null) callback.send(0,null);
        super.onDestroy();
    }
}
