package org.chromium.chrome.browser.compositor.overlays.strip;

import static org.chromium.build.NullUtil.assertNonNull;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.util.LruCache;
import android.util.SparseArray;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.R;
import org.chromium.chrome.browser.compositor.LayerTitleCache;
import org.chromium.chrome.browser.compositor.layouts.components.TintedCompositorButton;
import org.chromium.chrome.browser.compositor.layouts.components.TintedCompositorTextButton;
import org.chromium.chrome.browser.compositor.layouts.content.TitleBitmapFactory;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.browser.tab.TabFavicon;
import org.chromium.chrome.browser.tabmodel.TabModel;
import org.chromium.chrome.browser.tasks.tab_management.TabUiThemeProvider;
import org.chromium.chrome.browser.tasks.tab_management.TabUiThemeUtil;
import org.chromium.chrome.browser.ui.favicon.FaviconHelper.DefaultFaviconHelper;
import org.chromium.components.tab_groups.TabGroupId;
import org.chromium.ui.base.LocalizationUtils;
import org.chromium.ui.util.ColorUtils;
import org.chromium.ui.util.StyleUtils;

@NullMarked
final class AndroidTabStripView extends View {
    private record TitleKey(String title, String group, int color, boolean incognito) {}

    private final StripLayoutHelperManager mManager;
    private final float mDensity;
    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final SparseArray<Drawable> mDrawables = new SparseArray<>();
    private final DefaultFaviconHelper mDefaultFaviconHelper = new DefaultFaviconHelper();
    private final LruCache<TitleKey, Bitmap> mTitleCache =
            new LruCache<TitleKey, Bitmap>(2 * 1024 * 1024) {
                @Override
                protected int sizeOf(TitleKey key, Bitmap bitmap) {
                    return bitmap.getByteCount();
                }
            };
    private @Nullable TitleBitmapFactory mTitleFactory;
    private @Nullable TitleBitmapFactory mPrivateTitleFactory;
    private int mTitleFactoryHeight;
    private @Nullable StripLayoutTrailingButtonsCoordinator mTrailingButtons;
    private float mTopPadding;
    private float mScrimOpacity;
    private int mScrimColor;

    AndroidTabStripView(Context context, StripLayoutHelperManager manager) {
        super(context);
        mManager = manager;
        mDensity = context.getResources().getDisplayMetrics().density;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void updateFrame(
            StripLayoutTrailingButtonsCoordinator buttons,
            float topPadding,
            float scrimOpacity,
            int scrimColor,
            boolean visible) {
        mTrailingButtons = buttons;
        mTopPadding = topPadding;
        mScrimOpacity = scrimOpacity;
        mScrimColor = scrimColor;
        int width = Math.round(mManager.getWidth() * mDensity);
        int height = Math.round(mManager.getHeight() * mDensity);
        ViewGroup.LayoutParams params = getLayoutParams();
        if (params != null && (params.width != width || params.height != height)) {
            params.width = width;
            params.height = height;
            setLayoutParams(params);
        }
        setVisibility(visible && height > 0 ? VISIBLE : INVISIBLE);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(mManager.getBackgroundColor());
        var helper = mManager.getActiveStripLayoutHelper();
        var model = mManager.getTabModelForRendering();
        canvas.save();
        canvas.translate(0, mTopPadding * mDensity);
        canvas.clipRect(0, 0, getWidth(), getHeight() - mTopPadding * mDensity);
        for (var group : helper.getStripLayoutGroupTitlesToRender()) {
            if (group.isVisible()) drawGroup(canvas, group, model);
        }
        for (var tab : helper.getStripLayoutTabsToRender()) {
            if (tab.isVisible()) drawTab(canvas, tab, model);
        }
        drawFade(canvas, true, mManager.getLeftFadeOpacity(), mManager.getLeftFadeGradientWidth(),
                mManager.getLeftFadeOpaqueWidth(), helper.getLeftPaddingToDraw());
        drawFade(canvas, false, mManager.getRightFadeOpacity(), mManager.getRightFadeGradientWidth(),
                mManager.getRightFadeOpaqueWidth(), helper.getRightPaddingToDraw());
        drawButton(canvas, mManager.getNewTabButton(), mManager.getNewTabBtnVisualOffset());
        var buttons = mTrailingButtons;
        if (buttons != null) {
            drawButton(canvas, buttons.getModelSelectorButton(), 0);
            drawButton(canvas, buttons.getGlicButton(), 0);
            drawButton(canvas, buttons.getGlicActorButton(), 0);
        }
        drawButton(canvas, helper.getTabSearchButton(), 0);
        if (helper.isLinkDropIndicatorVisible()) {
            float x = helper.getLinkDropIndicatorXDp();
            drawResource(canvas, R.drawable.ic_tab_strip_drop_arrow,
                    rect(x - 8, 0, 16, 16),
                    TabUiThemeUtil.getLinkDropIndicatorColor(getContext(), mManager.isIncognito()),
                    1);
        }
        canvas.restore();
        if (mScrimOpacity > 0) {
            canvas.drawColor(withOpacity(mScrimColor, mScrimOpacity));
        }
    }

    private TitleBitmapFactory titleFactory(boolean incognito) {
        int height = Math.max(1, Math.round(mManager.getHeight() * mDensity));
        if (mTitleFactory == null || mPrivateTitleFactory == null
                || mTitleFactoryHeight != height) {
            mTitleFactory = new TitleBitmapFactory(getContext(), false, height);
            mPrivateTitleFactory = new TitleBitmapFactory(getContext(), true, height);
            mTitleFactoryHeight = height;
            mTitleCache.evictAll();
        }
        return assertNonNull(incognito ? mPrivateTitleFactory : mTitleFactory);
    }

    private void drawTab(Canvas canvas, StripLayoutTab stripTab, @Nullable TabModel model) {
        float topMargin = StripLayoutTab.getTopMargin();
        RectF bounds = rect(stripTab.getDrawX(), stripTab.getDrawY() + topMargin,
                stripTab.getWidth(), stripTab.getHeight() - stripTab.getBottomMargin() - topMargin);
        drawResource(canvas, stripTab.getResourceId(), bounds, stripTab.getTint(),
                stripTab.getContainerOpacity());
        boolean showOutline = mManager.shouldShowTabOutline(stripTab);
        if (showOutline) {
            drawResource(canvas, stripTab.getOutlineResourceId(), bounds,
                    mManager.getSelectedOutlineGroupTint(stripTab.getTabId(), true), 1);
        }
        if (stripTab.isKeyboardFocused()) {
            drawResource(canvas, showOutline && stripTab.isForegrounded()
                            ? TabUiThemeUtil.getSelectedTabInTabGroupKeyboardFocusDrawableRes()
                            : TabUiThemeUtil.getTabKeyboardFocusDrawableRes(), bounds,
                    stripTab.getKeyboardFocusRingColor(), 1);
        }

        boolean rtl = LocalizationUtils.isLayoutRtl();
        Drawable divider = getDrawable(stripTab.getDividerResourceId());
        float dividerWidth = divider == null ? 0 : divider.getIntrinsicWidth();
        float dividerHeight = divider == null ? 0 : divider.getIntrinsicHeight();
        float dividerOffset = stripTab.getDividerOffsetX() * mDensity;
        float dividerLeft = bounds.left + dividerOffset;
        float dividerRight = bounds.right - dividerWidth - dividerOffset;
        float dividerTop = bounds.top + StripLayoutTab.getContentOffsetY() * mDensity;
        if (stripTab.isStartDividerVisible()) {
            float x = rtl ? dividerRight : dividerLeft;
            drawResource(canvas, stripTab.getDividerResourceId(),
                    new RectF(x, dividerTop, x + dividerWidth, dividerTop + dividerHeight),
                    stripTab.getDividerTint(), 1);
        }
        if (stripTab.isEndDividerVisible()) {
            float x = rtl ? dividerLeft : dividerRight;
            drawResource(canvas, stripTab.getDividerResourceId(),
                    new RectF(x, dividerTop, x + dividerWidth, dividerTop + dividerHeight),
                    stripTab.getDividerTint(), 1);
        }

        Tab tab = model == null ? null : model.getTabById(stripTab.getTabId());
        var closeButton = stripTab.getCloseButton();
        float padding = stripTab.getContentPaddingX() * mDensity;
        float lineCenter = dividerTop + dividerHeight / 2;
        float start = rtl ? bounds.right - padding : bounds.left + padding;
        float end = rtl ? bounds.left + padding : bounds.right - padding;
        Drawable closeDrawable = getDrawable(closeButton.getResourceId());
        float closeIconWidth = closeDrawable == null ? 0 : closeDrawable.getIntrinsicWidth();
        float closeIconHeight = closeDrawable == null ? 0 : closeDrawable.getIntrinsicHeight();
        float closePadding = StripLayoutTab.getCloseButtonPadding() * mDensity;
        float closeWidth = closeIconWidth - closePadding
                + StripLayoutTab.getCloseButtonExtraOffset() * mDensity;
        float closeX = rtl ? bounds.left + padding - closePadding
                : bounds.right - padding - closeWidth;
        float closeY = dividerTop - Math.max(0, (closeIconHeight - dividerHeight) / 2);
        if (closeButton.isVisible() && closeButton.getOpacity() > 0) {
            end += rtl ? closeWidth : -closeWidth;
        }
        if (tab != null) {
            LayerTitleCache cache = mManager.getTitleCacheForRendering();
            boolean alert = stripTab.shouldShowAlertIndicator();
            if (!stripTab.shouldHideFavicon(alert)) {
                Bitmap favicon = TabFavicon.getBitmap(tab);
                if (favicon == null && cache != null) favicon = cache.getCachedTabFavicon(tab.getId());
                if (favicon == null) {
                    favicon = mDefaultFaviconHelper.getDefaultFaviconBitmap(
                            getContext(), tab.getUrl(), !tab.isIncognito(), false);
                }
                float size = stripTab.getFaviconSize() * mDensity;
                float iconStartPadding = getResources().getDimension(R.dimen.tab_title_favicon_start_padding);
                float iconEndPadding = getResources().getDimension(R.dimen.tab_title_favicon_end_padding);
                if (favicon != null && size > 0) {
                    start += (rtl ? -1 : 1) * iconStartPadding;
                    float x = rtl ? start - size : start;
                    RectF iconBounds = new RectF(x, lineCenter - size / 2,
                            x + size, lineCenter + size / 2);
                    if (stripTab.isLoading()) {
                        canvas.save();
                        canvas.rotate(stripTab.getLoadingSpinnerRotation(),
                                iconBounds.centerX(), iconBounds.centerY());
                        drawResource(canvas, tab.isIncognito() ? R.drawable.spinner_white
                                : R.drawable.spinner, iconBounds,
                                TabUiThemeUtil.getTabTextColor(getContext(), tab.isIncognito()), 1);
                        canvas.restore();
                    } else {
                        drawBitmap(canvas, favicon, iconBounds);
                    }
                    if (cache != null && cache.hasTabBubble(tab.getId())) {
                        drawTabBubble(canvas, iconBounds, rtl);
                    }
                    start += (rtl ? -1 : 1) * (size + iconEndPadding);
                }
            }
            if (alert) {
                float width = stripTab.getAlertIndicatorWidth() * mDensity;
                float spacing = closeButton.isVisible() && closeButton.getOpacity() > 0
                        ? (stripTab.getAlertIndicatorToCloseButtonSpacing()
                                - StripLayoutTab.getCloseButtonPadding()
                                - stripTab.getAlertIndicatorInternalPadding()) * mDensity : 0;
                end += rtl ? spacing : -spacing;
                float x = rtl ? end : end - width;
                drawResource(canvas, stripTab.getAlertIndicatorRes(),
                        new RectF(x, lineCenter - width / 2, x + width,
                                lineCenter + width / 2),
                        stripTab.getAlertIndicatorTint(), 1);
                int overlay = stripTab.getAlertIndicatorOverlayRes();
                float overlaySize = stripTab.getAlertIndicatorOverlayWidth() * mDensity;
                if (overlay > 0 && overlaySize > 0) {
                    canvas.save();
                    canvas.rotate(stripTab.getAlertIndicatorOverlayRotation(), x + width / 2, lineCenter);
                    drawResource(canvas, overlay, new RectF(x + (width - overlaySize) / 2,
                                    lineCenter - overlaySize / 2, x + (width + overlaySize) / 2,
                                    lineCenter + overlaySize / 2), stripTab.getAlertIndicatorTint(), 1);
                    canvas.restore();
                }
                end += (rtl ? 1 : -1) * (width + stripTab.getTitleToAlertIndicatorSpacing() * mDensity);
            }
            float hideTitleWidth = (StyleUtils.shouldApplyDesktopDensity() || stripTab.getIsPinned())
                    ? StripLayoutUtils.MIN_TAB_WIDTH_DESKTOP_DP : 0;
            if (alert) hideTitleWidth += stripTab.getAlertIndicatorWidth()
                    + stripTab.getTitleToAlertIndicatorSpacing();
            if (!stripTab.getIsPinned() && stripTab.getWidth() > hideTitleWidth) {
                String title = tab.getTitle();
                if (title.isEmpty()) title = tab.getUrl().getSpec();
                if (title.isEmpty()) title = getContext().getString(R.string.tab_loading_default_title);
                var key = new TitleKey(title, "", 0, tab.isIncognito());
                Bitmap bitmap = cache == null ? null : cache.getCachedTabTitle(tab.getId());
                if (bitmap == null) bitmap = mTitleCache.get(key);
                if (bitmap == null) {
                    bitmap = titleFactory(tab.isIncognito()).getTabTitleBitmap(title);
                    if (bitmap != null) mTitleCache.put(key, bitmap);
                }
                drawTitle(canvas, bitmap, title, start, end, lineCenter, rtl);
            }
        }
        drawButtonAt(canvas, closeButton, closeX, closeY);
        drawTabUnderline(canvas, stripTab, bounds, padding, rtl);
    }

    private void drawTabBubble(Canvas canvas, RectF icon, boolean rtl) {
        float outer = getResources().getDimension(R.dimen.compositor_tab_title_favicon_bubble_outer_size);
        float inner = getResources().getDimension(R.dimen.compositor_tab_title_favicon_bubble_inner_size);
        float offset = getResources().getDimension(R.dimen.compositor_tab_title_favicon_bubble_offset);
        float x = rtl ? icon.left - outer + offset : icon.right - offset;
        float centerX = x + outer / 2;
        float centerY = icon.bottom - offset + outer / 2;
        mPaint.setColor(TabUiThemeUtil.getTabStripBackgroundColor(getContext(), false));
        canvas.drawCircle(centerX, centerY, outer / 2, mPaint);
        mPaint.setColor(TabUiThemeProvider.getTabBubbleFillColor(getContext()));
        canvas.drawCircle(centerX, centerY, inner / 2, mPaint);
    }

    private void drawTabUnderline(Canvas canvas, StripLayoutTab tab, RectF bounds, float padding, boolean rtl) {
        float opacity = tab.getUnderlineOpacity();
        float width = bounds.width() - 2 * padding;
        if (opacity <= 0 || width <= 0) return;
        float thickness = StripLayoutTab.TAB_UNDERLINE_THICKNESS_DP * mDensity;
        float radius = StripLayoutTab.TAB_UNDERLINE_CORNER_RADIUS_DP * mDensity;
        float y = (tab.getDrawY() + tab.getHeight() - StripLayoutTab.TAB_UNDERLINE_BOTTOM_MARGIN_DP)
                * mDensity - thickness;
        float left = bounds.left + padding;
        float right = left + width;
        int start = TabUiThemeUtil.getTabUnderlineGradientStart(getContext());
        int end = TabUiThemeUtil.getTabUnderlineGradientEnd(getContext());
        mPaint.setColor(withOpacity(start, opacity));
        if (width >= StripLayoutTab.FAVICON_WIDTH * 2 * mDensity) {
            int[] colors = new int[3];
            for (int i = 0; i < colors.length; i++) {
                float ratio = (float) (0.5 + 0.5 * Math.cos(Math.PI
                        * (i / 2f - 2 * tab.getUnderlineShimmerOffset())));
                colors[i] = withOpacity(ColorUtils.overlayColor(end, start, ratio), opacity);
            }
            mPaint.setColor(Color.WHITE);
            mPaint.setShader(new LinearGradient(rtl ? right : left, y, rtl ? left : right, y,
                    colors, null, Shader.TileMode.CLAMP));
        }
        canvas.drawRoundRect(left, y, right, y + thickness, radius, radius, mPaint);
        mPaint.setShader(null);
    }

    private void drawGroup(
            Canvas canvas, StripLayoutGroupTitle group, @Nullable TabModel model) {
        RectF bounds = rect(group.getPaddedX(), group.getPaddedY(),
                group.getPaddedWidth(), group.getPaddedHeight());
        boolean rtl = LocalizationUtils.isLayoutRtl();
        if (group.isForegrounded()) {
            float width = (group.isCollapsed() ? group.getPaddedWidth()
                    : group.getBottomIndicatorWidth()) * mDensity;
            float start = StripLayoutGroupTitle.REORDER_BACKGROUND_PADDING_START * mDensity;
            float end = (group.isCollapsed() ? StripLayoutGroupTitle.REORDER_BACKGROUND_PADDING_START
                    : StripLayoutGroupTitle.REORDER_BACKGROUND_PADDING_END) * mDensity;
            float x = rtl ? bounds.right - width - end : bounds.left - start;
            float top = StripLayoutGroupTitle.REORDER_BACKGROUND_TOP_MARGIN * mDensity;
            float bottom = getHeight() - (mTopPadding
                    + StripLayoutGroupTitle.REORDER_BACKGROUND_BOTTOM_MARGIN) * mDensity;
            float radius = StripLayoutGroupTitle.REORDER_BACKGROUND_CORNER_RADIUS * mDensity;
            mPaint.setColor(group.getReorderBackgroundTint());
            canvas.drawRoundRect(x, top, x + width + start + end, bottom, radius, radius, mPaint);
        }
        mPaint.setColor(group.getTint());
        float radius = group.getCornerRadius() * mDensity;
        canvas.drawRoundRect(bounds, radius, radius, mPaint);

        float lineHeight = group.getBottomIndicatorHeight() * mDensity;
        float width = group.getBottomIndicatorWidth() * mDensity;
        float x = rtl ? bounds.right - width : bounds.left;
        float bottom = getHeight() - mTopPadding * mDensity;
        canvas.drawRoundRect(x, bottom - lineHeight, x + width, bottom,
                lineHeight / 2, lineHeight / 2, mPaint);

        if (group.getNotificationBubbleShown()) {
            float size = group.getBubbleSize() * mDensity;
            mPaint.setColor(group.getBubbleTint());
            canvas.drawCircle(group.getBubbleDrawX() * mDensity + size / 2,
                    bounds.centerY(), size / 2, mPaint);
        }
        if (group.isKeyboardFocused()) {
            float offset = group.getKeyboardFocusRingOffset() + group.getKeyboardFocusRingWidth();
            RectF ring = new RectF(bounds);
            ring.inset(-offset, -offset);
            drawResource(canvas, TabUiThemeUtil.getTabGroupIndicatorKeyboardFocusDrawableRes(),
                    ring, group.getKeyboardFocusRingColor(), 1);
        }

        String title = group.getTitle();
        if (title == null || model == null) return;
        var groupId = group.getTabGroupId();
        if (!model.containsTabGroup(TabGroupId.fromOptionalToken(groupId))) return;
        var key = new TitleKey(title, groupId.toString(), group.getTint(), group.isIncognito());
        LayerTitleCache cache = mManager.getTitleCacheForRendering();
        Bitmap bitmap = cache == null ? null : cache.getCachedGroupTitle(groupId);
        if (bitmap == null) bitmap = mTitleCache.get(key);
        if (bitmap == null) {
            bitmap = titleFactory(group.isIncognito())
                    .getGroupTitleBitmap(model, getContext(), groupId, title);
            if (bitmap != null) mTitleCache.put(key, bitmap);
        }
        float start = rtl ? bounds.right - group.getTitleStartPadding() * mDensity
                : bounds.left + group.getTitleStartPadding() * mDensity;
        float end = rtl ? bounds.left + group.getTitleEndPadding() * mDensity
                : bounds.right - group.getTitleEndPadding() * mDensity;
        end += (rtl ? 1 : -1) * group.getBubbleWidthWithPadding() * mDensity;
        View avatar = group.getSharedAvatarView();
        if (avatar != null && avatar.getWidth() > 0 && group.getAvatarWidthWithPadding() > 0) {
            canvas.save();
            canvas.translate(rtl ? start - avatar.getWidth() : start,
                    bounds.centerY() - avatar.getHeight() / 2f);
            avatar.draw(canvas);
            canvas.restore();
            start += (rtl ? -1 : 1) * group.getAvatarWidthWithPadding() * mDensity;
        }
        drawTitle(canvas, bitmap, title, start, end, bounds.centerY(), rtl);
    }

    private void drawButton(Canvas canvas, @Nullable TintedCompositorButton button, float xOffset) {
        if (button == null || !button.isVisible() || button.getOpacity() <= 0) return;
        drawButtonAt(canvas, button, (button.getDrawX() + xOffset) * mDensity,
                button.getDrawY() * mDensity);
    }

    private void drawButtonAt(Canvas canvas, TintedCompositorButton button, float x, float y) {
        if (!button.isVisible() || button.getOpacity() <= 0) return;
        Drawable icon = getDrawable(button.getResourceId());
        if (icon == null) return;
        RectF bounds = new RectF(x, y, x + icon.getIntrinsicWidth(), y + icon.getIntrinsicHeight());
        if (button.getShouldApplyHoverBackground()) {
            drawCenteredResource(canvas, button.getBackgroundResourceId(), bounds,
                    button.getBackgroundTint(), button.getOpacity());
        }
        drawResource(canvas, button.getResourceId(), bounds, button.getTint(), button.getOpacity());
        if (button.isKeyboardFocused()) {
            drawCenteredResource(canvas, TabUiThemeUtil.getCircularButtonKeyboardFocusDrawableRes(),
                    bounds, button.getKeyboardFocusRingColor(), 1);
        }
        if (button instanceof TintedCompositorTextButton textButton) {
            String label = textButton.getText();
            if (label == null || label.isEmpty()) return;
            Bitmap text = titleFactory(mManager.isIncognito())
                    .getButtonTextBitmap(label);
            boolean rtl = LocalizationUtils.isLayoutRtl();
            drawTitle(canvas, text, label,
                    rtl ? bounds.right - 24 * mDensity : bounds.left + 24 * mDensity,
                    rtl ? bounds.left : bounds.right, bounds.centerY(), rtl);
            drawButton(canvas, textButton.getDismissButton(), 0);
        }
    }

    private void drawFade(Canvas canvas, boolean left, float opacity, float gradientWidth,
            float opaqueWidth, float padding) {
        if (opacity <= 0 || gradientWidth <= 0) return;
        float edge = left ? padding * mDensity : getWidth() - padding * mDensity;
        float opaqueEnd = edge + (left ? 1 : -1) * opaqueWidth * mDensity;
        float inner = opaqueEnd + (left ? 1 : -1) * gradientWidth * mDensity;
        mPaint.setColor(withOpacity(mManager.getBackgroundColor(), opacity));
        canvas.drawRect(Math.min(edge, opaqueEnd), 0, Math.max(edge, opaqueEnd), getHeight(), mPaint);
        mPaint.setColor(Color.WHITE);
        mPaint.setShader(new LinearGradient(opaqueEnd, 0, inner, 0,
                withOpacity(mManager.getBackgroundColor(), opacity),
                Color.TRANSPARENT, Shader.TileMode.CLAMP));
        canvas.drawRect(Math.min(opaqueEnd, inner), 0, Math.max(opaqueEnd, inner), getHeight(), mPaint);
        mPaint.setShader(null);
    }

    private RectF rect(float x, float y, float width, float height) {
        return new RectF(x * mDensity, y * mDensity,
                (x + width) * mDensity, (y + height) * mDensity);
    }

    private void drawTitle(Canvas canvas, @Nullable Bitmap bitmap, String title, float start, float end,
            float center, boolean rtl) {
        if (bitmap == null || (rtl ? start <= end : end <= start)) return;
        float left = Math.min(start, end);
        float right = Math.max(start, end);
        float y = center - bitmap.getHeight() / 2f;
        float bottom = y + bitmap.getHeight();
        boolean overflow = bitmap.getWidth() > right - left;
        boolean titleRtl = LocalizationUtils.getFirstStrongCharacterDirection(title)
                == LocalizationUtils.RIGHT_TO_LEFT;
        canvas.save();
        canvas.clipRect(left, 0, right, getHeight());
        if (overflow) canvas.saveLayer(left, y, right, bottom, null);
        float x = (overflow ? titleRtl : rtl) ? right - bitmap.getWidth() : left;
        drawBitmap(canvas, bitmap, new RectF(x, y, x + bitmap.getWidth(), y + bitmap.getHeight()));
        if (overflow) {
            float fadeWidth = Math.min(right - left,
                    getResources().getDimension(R.dimen.border_texture_title_fade));
            float fadeStart = titleRtl ? left + fadeWidth : right - fadeWidth;
            float fadeEnd = titleRtl ? left : right;
            if (fadeWidth > 0) {
                mPaint.setColor(Color.WHITE);
                mPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
                mPaint.setShader(new LinearGradient(fadeStart, y, fadeEnd, y,
                        Color.WHITE, Color.TRANSPARENT, Shader.TileMode.CLAMP));
                canvas.drawRect(Math.min(fadeStart, fadeEnd), y, Math.max(fadeStart, fadeEnd),
                        bottom, mPaint);
                mPaint.setShader(null);
                mPaint.setXfermode(null);
            }
            canvas.restore();
        }
        canvas.restore();
    }

    private void drawBitmap(Canvas canvas, Bitmap bitmap, RectF bounds) {
        mPaint.setColor(Color.WHITE);
        canvas.drawBitmap(bitmap, null, bounds, mPaint);
    }

    private void drawResource(Canvas canvas, int resource, RectF bounds, int tint, float opacity) {
        if (bounds.isEmpty() || opacity <= 0) return;
        Drawable drawable = getDrawable(resource);
        if (drawable == null) return;
        drawable.setBounds(Math.round(bounds.left), Math.round(bounds.top),
                Math.round(bounds.right), Math.round(bounds.bottom));
        drawable.setTint(tint);
        drawable.setAlpha(Math.round(Math.min(1, opacity) * 255));
        drawable.draw(canvas);
    }

    private void drawCenteredResource(Canvas canvas, int resource, RectF bounds, int tint, float opacity) {
        Drawable drawable = getDrawable(resource);
        if (drawable == null) return;
        float halfWidth = drawable.getIntrinsicWidth() / 2f;
        float halfHeight = drawable.getIntrinsicHeight() / 2f;
        drawResource(canvas, resource, new RectF(bounds.centerX() - halfWidth,
                bounds.centerY() - halfHeight, bounds.centerX() + halfWidth,
                bounds.centerY() + halfHeight), tint, opacity);
    }

    private @Nullable Drawable getDrawable(int resource) {
        if (resource <= 0) return null;
        Drawable drawable = mDrawables.get(resource);
        if (drawable == null) {
            drawable = getContext().getDrawable(resource);
            if (drawable == null) return null;
            drawable = drawable.mutate();
            mDrawables.put(resource, drawable);
        }
        return drawable;
    }

    private static int withOpacity(int color, float opacity) {
        return (color & 0x00ffffff)
                | (Math.round(Color.alpha(color) * Math.min(1, opacity)) << 24);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        var filter = mManager.getEventFilter();
        if (filter == null) return false;
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN
                && !filter.onInterceptTouchEvent(event, false)) return false;
        return filter.onTouchEvent(event);
    }

    @Override
    public boolean onHoverEvent(MotionEvent event) {
        var filter = mManager.getEventFilter();
        return filter != null && filter.onHoverEvent(event);
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent event) {
        var filter = mManager.getEventFilter();
        return filter != null && filter.onGenericMotionEvent(event);
    }
}
