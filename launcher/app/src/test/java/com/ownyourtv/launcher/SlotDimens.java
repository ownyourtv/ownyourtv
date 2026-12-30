package com.ownyourtv.launcher;

import com.ownyourtv.sdk.HomePlacement;

import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

/**
 * Test only: the slot's real dimens, read from res/values/ownyourtv.xml and turned into pixels as
 * {@code Resources.getDimensionPixelSize} does, so the geometry tests follow the values the launcher ships. Also builds
 * the geometries the way {@link HomeAdHost} does.
 */
final class SlotDimens {
    private static final Map<String, Float> DP = load();

    private final float density;

    SlotDimens(float density) {
        this.density = density;
    }

    private static Map<String, Float> load() {
        File file = new File("src/main/res/values/ownyourtv.xml");
        if (!file.isFile()) file = new File("app/src/main/res/values/ownyourtv.xml");
        if (!file.isFile()) throw new IllegalStateException("ownyourtv.xml not found from " + new File(".").getAbsolutePath());
        try {
            NodeList dimens = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
                    .getElementsByTagName("dimen");
            Map<String, Float> values = new HashMap<>();
            for (int i = 0; i < dimens.getLength(); i++) {
                Element dimen = (Element) dimens.item(i);
                String text = dimen.getTextContent().trim();
                if (!text.endsWith("dp") && !text.endsWith("sp")) {
                    throw new IllegalStateException(dimen.getAttribute("name") + " is not in dp or sp: " + text);
                }
                values.put(dimen.getAttribute("name"), Float.parseFloat(text.substring(0, text.length() - 2)));
            }
            return values;
        } catch (Exception e) {
            throw new IllegalStateException("cannot read ownyourtv.xml", e);
        }
    }

    /** As TypedValue.complexToDimensionPixelSize: rounded, and at least 1 for a value that is not 0. */
    int px(String name) {
        Float dp = DP.get(name);
        if (dp == null) throw new IllegalArgumentException("no dimen " + name);
        float f = dp * density;
        int px = (int) (f >= 0 ? f + 0.5f : f - 0.5f);
        if (px != 0 || dp == 0) return px;
        return dp > 0 ? 1 : -1;
    }

    HeadingStrip strip() {
        return new HeadingStrip(px("oytv_rich_heading_gap_above"), px("oytv_rich_heading_height"),
                px("oytv_rich_heading_gap_below"), px("oytv_rich_heading_clearance"));
    }

    HomeBannerGeometry banner(SlotLayout layout) {
        HomePlacement placement = HomePlacement.BANNER_4_1;
        return new HomeBannerGeometry(layout, px("oytv_ad_banner_min_band"), px("oytv_ad_banner_margin_top"),
                px("oytv_ad_banner_margin_side"), strip(), placement.aspectWidth(), placement.aspectHeight());
    }

    HomeTileGeometry tile(SlotLayout layout) {
        HomePlacement placement = HomePlacement.TILE_16_9;
        return new HomeTileGeometry(layout, px("oytv_ad_tile_min_band"), px("oytv_ad_tile_height"),
                px("oytv_ad_tile_margin_top"), px("oytv_ad_tile_margin_bottom"), px("oytv_ad_tile_margin_side"),
                px("oytv_ad_tile_title_gap"), px("oytv_ad_tile_title_min_width"),
                placement.aspectWidth(), placement.aspectHeight());
    }
}
