package com.ownyourtv.launcher;

import android.view.ViewGroup;
import android.widget.FrameLayout;

import com.gathin.tvhome.ClockDream;
import com.ownyourtv.sdk.SponsoredScreensaver;

/**
 * The sponsored screensaver (the ad server contract, section 6, "The sponsored screensaver"): the
 * TV's screensaver while the SDK's takeover has made it the chosen one. Upstream's clock screensaver is its base and is
 * what shows when there is no ad; this adds one full-screen layer above the clock for the ad pictures, which the SDK
 * fills ({@link SponsoredScreensaver}), and changes nothing of the clock. Any key ends it, as the clock's.
 *
 * <p>The screen is kept bright while a picture shows, and goes back to the clock's own setting (not bright) when none
 * does. Runs in the launcher's main process, which Android may start only for it.
 */
public final class SponsoredDream extends ClockDream {
    private SponsoredScreensaver host;

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        FrameLayout layer = new FrameLayout(this);
        addContentView(layer, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        host = new SponsoredScreensaver(this, layer, this::setScreenBright);
    }

    @Override
    public void onDreamingStarted() {
        super.onDreamingStarted();
        if (host != null) host.onDreamingStarted();
    }

    @Override
    public void onDreamingStopped() {
        if (host != null) host.onDreamingStopped();
        super.onDreamingStopped();
    }

    @Override
    public void onDetachedFromWindow() {
        if (host != null) host.onDetachedFromWindow();
        super.onDetachedFromWindow();
    }
}
