package com.ownyourtv.setup;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The tested per-model lists of the clean-up (D.b step 3): the asset {@code oytv-cleanup.json}, made from
 * {@code launcher/setup/cleanup-models.json} and the examples' lists by {@code tools/oytv_cleanup_asset.py}. Read
 * defensively: a version other than {@value #VERSION}, or anything not as written (a name that is not a package name,
 * a field missing or of another kind), is no models at all, so a damaged asset never switches anything off. Immutable;
 * free of Android (the host reads the asset and passes its text).
 */
public final class CleanupModels {
    /** The asset's name in the APK's assets. */
    public static final String ASSET = "oytv-cleanup.json";
    static final int VERSION = 1;

    /** No model is tagged. */
    public static final CleanupModels NONE = new CleanupModels(Collections.emptyList());

    private final List<Model> models;

    private CleanupModels(List<Model> models) {
        this.models = Collections.unmodifiableList(models);
    }

    /** The asset's text as models; {@link #NONE} when it is not as written. */
    public static CleanupModels parse(String text) {
        if (text == null) return NONE;
        try {
            JSONObject json = new JSONObject(text);
            if (json.getInt("version") != VERSION) return NONE;
            JSONArray list = json.getJSONArray("models");
            List<Model> out = new ArrayList<>();
            for (int i = 0; i < list.length(); i++) out.add(model(list.getJSONObject(i)));
            return new CleanupModels(out);
        } catch (JSONException | RuntimeException notAsWritten) {
            return NONE;
        }
    }

    private static Model model(JSONObject json) throws JSONException {
        String folder = json.getString("folder");
        String device = json.getString("device");
        String model = json.getString("model");
        if (folder.isEmpty() || device.isEmpty() || model.isEmpty()) throw new JSONException("empty");
        List<String> packages = names(json.getJSONArray("packages"));
        List<Group> family = new ArrayList<>();
        JSONArray groups = json.getJSONArray("family");
        for (int i = 0; i < groups.length(); i++) {
            JSONObject group = groups.getJSONObject(i);
            String id = group.getString("group");
            String label = group.getString("label");
            if (id.isEmpty() || label.trim().isEmpty()) throw new JSONException("empty group");
            family.add(new Group(id, label, names(group.getJSONArray("packages"))));
        }
        JSONArray keys = json.getJSONArray("app_keys");
        List<String> appKeys = new ArrayList<>();
        for (int i = 0; i < keys.length(); i++) appKeys.add(keys.getString(i));
        return new Model(folder, device, model, packages, family, appKeys);
    }

    private static List<String> names(JSONArray array) throws JSONException {
        Set<String> out = new LinkedHashSet<>();
        for (int i = 0; i < array.length(); i++) {
            String name = array.getString(i);
            if (!HomeSetupCommands.isPackage(name)) throw new JSONException("not a package name");
            out.add(name);
        }
        return new ArrayList<>(out);
    }

    public List<Model> all() {
        return models;
    }

    /** The model tagged for this TV: both {@code ro.product.device} and {@code ro.product.model} equal; or null. */
    public Model forTv(String device, String model) {
        if (device == null || model == null) return null;
        for (Model m : models) {
            if (m.device.equals(device) && m.model.equals(model)) return m;
        }
        return null;
    }

    /** The model of {@code folder}, or null. */
    public Model byFolder(String folder) {
        for (Model m : models) {
            if (m.folder.equals(folder)) return m;
        }
        return null;
    }

    /** One tagged model. Immutable. */
    public static final class Model {
        private final String folder;
        private final String device;
        private final String model;
        private final List<String> packages;
        private final List<Group> family;
        private final List<String> appKeys;

        Model(String folder, String device, String model, List<String> packages, List<Group> family,
              List<String> appKeys) {
            this.folder = folder;
            this.device = device;
            this.model = model;
            this.packages = Collections.unmodifiableList(new ArrayList<>(packages));
            this.family = Collections.unmodifiableList(new ArrayList<>(family));
            this.appKeys = Collections.unmodifiableList(new ArrayList<>(appKeys));
        }

        /** Its folder under {@code examples/}: the record's name for it. */
        public String folder() {
            return folder;
        }

        /** The tested list's packages, switched off whatever the viewer ticks. */
        public List<String> packages() {
            return packages;
        }

        /** The family things, each a row of the offer, not ticked. */
        public List<Group> family() {
            return family;
        }

        /** The remote's app buttons of this model (upstream's {@code app_keys} entries). */
        public List<String> appKeys() {
            return appKeys;
        }

        /** The group {@code id}, or null. */
        public Group group(String id) {
            for (Group g : family) {
                if (g.id.equals(id)) return g;
            }
            return null;
        }

        /** Every package this model's list and groups name, in order, without repeats. */
        public List<String> allPackages() {
            Set<String> out = new LinkedHashSet<>(packages);
            for (Group g : family) out.addAll(g.packages);
            return new ArrayList<>(out);
        }

        @Override
        public String toString() {
            return "Model{" + folder + ", " + packages.size() + " packages, " + family.size() + " groups}";
        }
    }

    /** A family group: one row of the offer. Immutable. */
    public static final class Group {
        private final String id;
        private final String label;
        private final List<String> packages;

        Group(String id, String label, List<String> packages) {
            this.id = id;
            this.label = label;
            this.packages = Collections.unmodifiableList(new ArrayList<>(packages));
        }

        public String id() {
            return id;
        }

        /** The row's text, as the asset gives it. */
        public String label() {
            return label;
        }

        public List<String> packages() {
            return packages;
        }
    }
}
