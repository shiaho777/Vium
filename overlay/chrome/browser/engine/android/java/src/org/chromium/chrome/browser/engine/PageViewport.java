package org.chromium.chrome.browser.engine;

import android.graphics.RectF;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;

import org.chromium.build.annotations.NullMarked;

@NullMarked
public final class PageViewport {
    private PageViewport() {}

    public static void setBounds(FrameLayout container, View surface, RectF viewport) {
        if (surface.getParent() != container) return;

        int paddingLeft = container.getPaddingLeft();
        int paddingTop = container.getPaddingTop();
        int right = Math.max(paddingLeft, container.getWidth() - container.getPaddingRight());
        int bottom = Math.max(paddingTop, container.getHeight() - container.getPaddingBottom());
        int left = Math.min(right, Math.max(paddingLeft, Math.round(viewport.left)));
        int top = Math.min(bottom, Math.max(paddingTop, Math.round(viewport.top)));
        int width = Math.max(0, Math.min(right, Math.round(viewport.right)) - left);
        int height = Math.max(0, Math.min(bottom, Math.round(viewport.bottom)) - top);
        int leftMargin = left - paddingLeft;
        int topMargin = top - paddingTop;
        int gravity = Gravity.TOP | Gravity.LEFT;

        boolean paramsMatch = surface.getLayoutParams() instanceof FrameLayout.LayoutParams current
                && current.width == width
                && current.height == height
                && current.gravity == gravity
                && current.leftMargin == leftMargin
                && current.topMargin == topMargin
                && current.rightMargin == 0
                && current.bottomMargin == 0
                && !current.isMarginRelative();
        if (!paramsMatch) {
            var params = new FrameLayout.LayoutParams(width, height, gravity);
            params.leftMargin = leftMargin;
            params.topMargin = topMargin;
            surface.setLayoutParams(params);
        }
        if (surface.getWidth() != width || surface.getHeight() != height
                || surface.getLeft() != left || surface.getTop() != top) {
            surface.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            surface.layout(left, top, left + width, top + height);
        }
    }
}
