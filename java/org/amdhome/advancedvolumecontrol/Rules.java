package org.amdhome.advancedvolumecontrol;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The stream rules from assets/streams.json: which streams are never offered, which start
 * selected (autodetect), which page each one goes on, and the labels shown on screen.
 *
 * Patterns in the file are stream names with * as a wildcard: "EMERGENCY*", "*_MUSIC", "*NAVI*".
 */
final class Rules {

    /** A stream pattern paired with a value: a feature name, or a page name. */
    private static final class Rule {
        final Pattern streamPattern;
        final String value;

        Rule(Pattern streamPattern, String value) {
            this.streamPattern = streamPattern;
            this.value = value;
        }

        boolean matches(String streamName) {
            return streamPattern.matcher(streamName).matches();
        }
    }

    /** Page names, in the order they're listed on the left. */
    final List<String> pageNames = new ArrayList<String>();

    /** The stream that has an on/off switch: level 0 means beep off. */
    final String beepStreamName;

    private final List<Pattern> defaultOrder = new ArrayList<Pattern>();
    private final List<Pattern> deniedStreams = new ArrayList<Pattern>();
    private final List<Pattern> coreStreams = new ArrayList<Pattern>();
    private final List<Pattern> manualOnlyStreams = new ArrayList<Pattern>();
    private final List<Rule> hideIfFeatureRules = new ArrayList<Rule>();   // value: a feature that hides the stream
    private final List<Rule> featureRules = new ArrayList<Rule>();         // value: a feature the stream needs
    private final List<Rule> pageRules = new ArrayList<Rule>();            // value: a page name
    private final Map<String, String> labels = new HashMap<String, String>();
    private final int defaultPageIndex;

    Rules(Context context) throws Exception {
        JSONObject json = new JSONObject(readAll(context.getAssets().open("streams.json")));

        JSONArray pages = json.getJSONArray("pages");
        for (int i = 0; i < pages.length(); i++) pageNames.add(pages.getString(i));
        defaultPageIndex = Math.max(0, pageNames.indexOf(json.optString("default_page", "Other")));

        readPatterns(json.getJSONArray("deny"), deniedStreams);

        JSONObject autodetect = json.getJSONObject("autodetect");
        JSONArray manualOnly = autodetect.optJSONArray("manual_only");
        if (manualOnly != null) readPatterns(manualOnly, manualOnlyStreams);

        readPatterns(autodetect.getJSONArray("core"), coreStreams);
        readRules(autodetect.optJSONArray("hide_if_feature"), hideIfFeatureRules);
        readRules(autodetect.getJSONArray("feature"), featureRules);

        readRules(json.getJSONArray("page_rules"), pageRules);

        beepStreamName = json.optString("beep", "MICOM_BEEP");

        JSONObject labelObject = json.optJSONObject("labels");
        if (labelObject != null) {
            for (Iterator<String> names = labelObject.keys(); names.hasNext(); ) {
                String streamName = names.next();
                labels.put(streamName, labelObject.getString(streamName));
            }
        }

        JSONArray order = json.optJSONArray("default_order");
        if (order != null) readPatterns(order, defaultOrder);
    }

    /** Never offered: safety audio, microphones, non-audio states. */
    boolean isDenied(String streamName) {
        return matchesAny(deniedStreams, streamName);
    }

    /**
     * Should this stream start out selected? Only called for streams the car has and that
     * aren't denied; every one of them is listed in Select streams either way.
     *
     * @param streamName  Kia's constant name, e.g. "FM", "AAMUSIC", "MICOM_BEEP"
     * @param carFeatures the car's feature flags (pm list features)
     * @param seenStreams streams this app has seen playing at least once
     */
    boolean autodetect(String streamName, Set<String> carFeatures, Set<String> seenStreams) {

        if (isManualOnly(streamName)) return false;
        // 1. Kia hides this stream's setting on this car (beep with "beep.hide_beep"): unchecked.
        //    Checked first, so it wins over the core list.
        for (Rule rule : hideIfFeatureRules) {
            if (rule.matches(streamName) && carFeatures.contains(rule.value)) return false;
        }

        // 2. Every Gen5W unit has it, or it has played on this car: checked
        if (matchesAny(coreStreams, streamName) || seenStreams.contains(streamName)) return true;

        // 3. Optional streams: checked only if the car has the feature that goes with them.
        //    The first matching rule decides.
        for (Rule rule : featureRules) {
            if (rule.matches(streamName)) return carHasFeature(carFeatures, rule.value);
        }

        // 4. No rule knows this stream: unchecked
        return false;
    }

    /** Index into pageNames: the first matching page rule, or the default page ("Other"). */
    int pageIndexFor(String streamName) {
        for (Rule rule : pageRules) {
            if (rule.matches(streamName)) {
                int pageIndex = pageNames.indexOf(rule.value);
                return pageIndex >= 0 ? pageIndex : defaultPageIndex;
            }
        }
        return defaultPageIndex;
    }

    /** The friendly name from the file, or the constant name if there isn't one. */
    String labelFor(String streamName) {
        String label = labels.get(streamName);
        return label != null ? label : streamName;
    }

    /** Generate default order of the streams **/
    int defaultOrderIndex(String streamName) {
        for (int i = 0; i < defaultOrder.size(); i++) {
            if (defaultOrder.get(i).matcher(streamName).matches()) return i;
        }
        return defaultOrder.size();
    }

    /** Streams that are never selected automatically; the user can still check them. */
    boolean isManualOnly(String streamName) {
    return matchesAny(manualOnlyStreams, streamName);
}

    /** True if any of the car's features contains this text, ignoring case ("carplay", "melon"). */
    private static boolean carHasFeature(Set<String> carFeatures, String featureText) {
        String wanted = featureText.toLowerCase();
        for (String feature : carFeatures) {
            if (feature.toLowerCase().contains(wanted)) return true;
        }
        return false;
    }

    private static boolean matchesAny(List<Pattern> patterns, String streamName) {
        for (Pattern pattern : patterns) {
            if (pattern.matcher(streamName).matches()) return true;
        }
        return false;
    }

    /** "EMERGENCY*" -> a regex matching EMERGENCY followed by anything. Only * is special. */
    private static Pattern patternFromGlob(String glob) {
        StringBuilder regex = new StringBuilder();
        String[] literalParts = glob.split("\\*", -1);
        for (int i = 0; i < literalParts.length; i++) {
            if (i > 0) regex.append(".*");
            regex.append(Pattern.quote(literalParts[i]));
        }
        return Pattern.compile(regex.toString());
    }

    /** ["FM", "AM*"] -> patterns */
    private static void readPatterns(JSONArray globs, List<Pattern> into) throws Exception {
        for (int i = 0; i < globs.length(); i++) into.add(patternFromGlob(globs.getString(i)));
    }

    /** [["AA*", "connectivity.androidauto"], ...] -> rules. A missing list is just empty. */
    private static void readRules(JSONArray pairs, List<Rule> into) throws Exception {
        if (pairs == null) return;
        for (int i = 0; i < pairs.length(); i++) {
            JSONArray pair = pairs.getJSONArray(i);
            into.add(new Rule(patternFromGlob(pair.getString(0)), pair.getString(1)));
        }
    }

    private static String readAll(InputStream input) throws Exception {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) > 0) bytes.write(buffer, 0, count);
            return bytes.toString("UTF-8");
        } finally {
            input.close();
        }
    }
}
