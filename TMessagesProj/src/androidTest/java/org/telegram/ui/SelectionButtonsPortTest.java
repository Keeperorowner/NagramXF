package org.telegram.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.telegram.ui.CanaryRegressionTest.activity;
import static org.telegram.ui.CanaryRegressionTest.onUi;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.junit.Test;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory;
import org.telegram.ui.Components.blur3.drawable.color.impl.BlurredBackgroundProviderImpl;
import org.telegram.ui.Components.chat.layouts.ChatActivityActionsButtonsLayout;
import org.telegram.utils.glass.source.GlassSourceColor;

/** The reply and forward buttons that replace the input field while messages are selected. */
public final class SelectionButtonsPortTest {
    private static final int TEXT = 0xFF102030, ICON = 0xFF405060, PRIMARY = 0xFF708090;

    private static final class Colors implements Theme.ResourcesProvider {
        boolean compact;

        @Override public int getColor(int key) {
            if (key == Theme.key_glass_defaultText) return TEXT;
            if (key == Theme.key_glass_defaultIcon) return ICON;
            if (key == Theme.key_windowBackgroundWhiteBlackText) return PRIMARY;
            return Theme.getColor(key);
        }
        @Override public boolean isDark() { return false; }
        @Override public boolean isCompactMode() { return compact; }
    }

    private static void draw(View view) {
        int width = AndroidUtilities.dp(360), height = AndroidUtilities.dp(56);
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, width, height);
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(bitmap));
        bitmap.recycle();
    }

    private static void assertColors(View button, int text, int icon) {
        TextView label = (TextView) ((ViewGroup) button).getChildAt(0);
        assertEquals(text, label.getCurrentTextColor());
        Drawable image = null;
        for (Drawable drawable : label.getCompoundDrawables()) {
            if (drawable != null) image = drawable;
        }
        assertNotNull(image);
        assertEquals(new PorterDuffColorFilter(icon, PorterDuff.Mode.MULTIPLY), image.getColorFilter());
    }

    @Test
    public void selectionButtonsDrawAndKeepTheirColorsWhenTheLeftButtonChanges() throws Exception {
        onUi(() -> {
            Colors colors = new Colors();
            ChatActivityActionsButtonsLayout layout = new ChatActivityActionsButtonsLayout(activity, colors,
                    BlurredBackgroundProviderImpl.topPanelChatActivity(null),
                    new BlurredBackgroundDrawableViewFactory(new GlassSourceColor()));
            layout.showReplyButton(true, false);
            layout.showForwardButton(true, false);
            layout.setTotalVisibilityFactor(1f);
            draw(layout);
            assertColors(layout.getReplyButton(), TEXT, ICON);
            assertColors(layout.getForwardButton(), TEXT, ICON);

            colors.compact = true;
            draw(layout);
            assertColors(layout.getReplyButton(), PRIMARY, PRIMARY);
            assertColors(layout.getForwardButton(), PRIMARY, PRIMARY);

            layout.setReplyButtonTextAndIcon("Save", R.drawable.msg_saved);
            draw(layout);
            assertColors(layout.getReplyButton(), PRIMARY, PRIMARY);
            layout.updateColors();
            return null;
        });
    }
}
