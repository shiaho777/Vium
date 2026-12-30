package org.chromium.chrome.browser.local;

import android.content.SharedPreferences;
import android.view.MotionEvent;

import org.chromium.chrome.R;
import org.chromium.chrome.browser.ChromeTabbedActivity;
import org.chromium.chrome.browser.device.DeviceClassManager;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.browser.toolbar.ControlContainer;
import org.chromium.chrome.browser.toolbar.ToolbarPositionController;
import org.chromium.components.browser_ui.widget.gesture.SwipeGestureListener.ScrollDirection;
import org.chromium.components.browser_ui.widget.gesture.SwipeGestureListener.SwipeHandler;

final class PhoneGestures implements SwipeHandler {
    enum Slot {
        LEFT(R.string.vium_swipe_left),
        RIGHT(R.string.vium_swipe_right),
        INWARD(R.string.vium_swipe_inward),
        HOLD(R.string.vium_hold_menu);

        final int title;
        final String key;

        Slot(int title) {
            this.title = title;
            key = "gesture_" + name();
        }

        QuickActions.Action get(SharedPreferences prefs) {
            String name = prefs.getString(key, "");
            return QuickActions.action(name);
        }
    }

    private final ChromeTabbedActivity mActivity;
    private final SwipeHandler mOriginal;
    private final SharedPreferences mPrefs;
    private QuickActions.Action mAction;
    private Tab mTab;
    private int mDirection;
    private float mX;
    private float mY;
    private boolean mFirstMove;

    static void install(ChromeTabbedActivity activity) {
        ControlContainer container = activity.findViewById(R.id.control_container);
        var holder = activity.getCompositorViewHolderSupplier().get();
        if (holder == null || container == null || !DeviceClassManager.enableToolbarSwipe()) return;
        var layout = holder.getLayoutManager();
        if (layout == null) return;
        var original = layout.getToolbarSwipeHandler();
        if (original != null) container.setSwipeHandler(new PhoneGestures(activity, original));
    }

    private PhoneGestures(ChromeTabbedActivity activity, SwipeHandler original) {
        mActivity = activity;
        mOriginal = original;
        mPrefs = PhoneBrowsing.prefs(activity);
    }

    @Override
    public boolean isSwipeEnabled(int direction, MotionEvent event) {
        return mOriginal.isSwipeEnabled(direction, event);
    }

    @Override
    public void onSwipeStarted(int direction, MotionEvent event) {
        Tab tab = mActivity.getActivityTab();
        Slot slot = switch (direction) {
            case ScrollDirection.LEFT -> Slot.LEFT;
            case ScrollDirection.RIGHT -> Slot.RIGHT;
            case ScrollDirection.UP -> ToolbarPositionController.shouldShowToolbarOnTop(tab) ? null : Slot.INWARD;
            case ScrollDirection.DOWN -> ToolbarPositionController.shouldShowToolbarOnTop(tab) ? Slot.INWARD : null;
            default -> null;
        };
        var action = slot == null || mPrefs.getBoolean(PhoneBrowsing.CLASSIC, false) ? null : slot.get(mPrefs);
        if (action == null || !action.available(tab) || event.getPointerCount() != 1) {
            mOriginal.onSwipeStarted(direction, event);
            return;
        }
        mTab = tab;
        mAction = action;
        mDirection = direction;
        mFirstMove = true;
    }

    @Override
    public void onSwipeUpdated(MotionEvent event, float tx, float ty, float dx, float dy) {
        if (mAction == null) {
            mOriginal.onSwipeUpdated(event, tx, ty, dx, dy);
            return;
        }
        if (event.getPointerCount() != 1) mTab = null;
        if (mFirstMove) {
            mFirstMove = false;
            mX = event.getRawX() - dx;
            mY = event.getRawY() - dy;
        }
    }

    @Override
    public void onFling(int direction, MotionEvent event, float tx, float ty, float vx, float vy) {
        if (mAction == null) mOriginal.onFling(direction, event, tx, ty, vx, vy);
    }

    @Override
    public void onSwipeFinished(MotionEvent event) {
        if (mAction == null) {
            mOriginal.onSwipeFinished(event);
            return;
        }
        var action = mAction;
        var tab = mTab;
        mAction = null;
        mTab = null;
        if (event.getActionMasked() != MotionEvent.ACTION_UP || event.getPointerCount() != 1
                || mFirstMove || tab == null || tab != mActivity.getActivityTab()
                || mPrefs.getBoolean(PhoneBrowsing.CLASSIC, false)) return;
        float dx = event.getRawX() - mX;
        float dy = event.getRawY() - mY;
        float distance = switch (mDirection) {
            case ScrollDirection.LEFT -> -dx;
            case ScrollDirection.RIGHT -> dx;
            case ScrollDirection.UP -> -dy;
            default -> dy;
        };
        float across = mDirection == ScrollDirection.LEFT || mDirection == ScrollDirection.RIGHT ? dy : dx;
        if (distance >= mPrefs.getInt(PhoneBrowsing.STYLE + "distance",40) * mActivity.getResources().getDisplayMetrics().density
                && distance > Math.abs(across)) action.run(mActivity);
    }
}
