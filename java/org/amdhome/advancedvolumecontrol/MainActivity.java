package org.amdhome.advancedvolumecontrol;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.content.pm.FeatureInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One screen: a top bar (title, Select streams, Autodetect), the pages on the left, and one
 * column per stream on the right (name, +, level, -). In Select streams mode the right side
 * becomes a checklist of every stream on that page.
 */
public final class MainActivity extends Activity {
    private static final String TAG = "advVolCtrl";

    private static final int COLOR_BACKGROUND = 0xff0b0b14;
    private static final int COLOR_PANEL = 0xff15151f;
    private static final int COLOR_ACCENT = 0xff680f5f;
    private static final int COLOR_TEXT = 0xffeeeeee;
    private static final int COLOR_TEXT_DIM = 0xff8a8a99;
    private static final int COLOR_SELECTED_PAGE = 0xff2a2340;
    private static final int COLOR_PLAYING_COLUMN = 0xff2e1230;
    private static final int COLOR_CHECKED_ROW = 0xff241d38;

    private static final long REFRESH_INTERVAL_MS = 500;   // App re-reads volume levels at this interval

    private static final String PREFS_NAME = "streams";
    private static final String PREF_SELECTED = "selected";               // old: unordered set, only read to migrate
    private static final String PREF_SELECTED_ORDER = "selected_order";   // comma-separated, in display order
    private static final String PREF_SEEN = "seen";

    /** A stream this car has (getVolume >= 0) that isn't denied. */
    private static final class Stream {
        String name;          // Kia's constant name, e.g. "FM"
        String label;         // shown on screen, e.g. "FM radio"
        int id;               // Kia's stream type number, e.g. 38
        int pageIndex;
        int minLevel, maxLevel;
        int level;
        // views, while the stream's page is showing
        LinearLayout column;
        TextView levelText;
        TextView playingTag;
    }

    private Audio audio;
    private Rules rules;
    private SharedPreferences prefs;
    private Set<String> carFeatures;

    private final List<Stream> availableStreams = new ArrayList<Stream>();
    private final Map<Integer, Stream> streamsById = new HashMap<Integer, Stream>();
    private final Map<String, Stream> streamsByName = new HashMap<String, Stream>();
    private List<String> selectedOrder;        // checked in Select streams, in display order
    private Set<String> seenStreamNames;       // have played at least once

    private int currentPageIndex = 0;
    private int playingStreamId = -1;
    private boolean selectMode;

    private LinearLayout pageList;
    private LinearLayout pageContent;
    private Button selectButton;
    private Button autodetectButton;

    private final Handler handler = new Handler();
    private final Runnable refreshLoop = new Runnable() {
        public void run() {
            refreshLevels();
            handler.postDelayed(this, REFRESH_INTERVAL_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        try {
            rules = new Rules(this);
        } catch (Exception e) {
            Log.e(TAG, "assets/streams.json", e);
            showError("The stream rules (assets/streams.json) couldn't be read: " + e);
            return;
        }
        try {
            audio = new Audio(this);
        } catch (Exception e) {
            Log.e(TAG, "MicomAudioManager not available", e);
            showError("This head unit's audio service isn't available (MicomAudioManager not found).");
            return;
        }

        carFeatures = new HashSet<String>();
        FeatureInfo[] features = getPackageManager().getSystemAvailableFeatures();
        if (features != null) {
            for (FeatureInfo feature : features) {
                if (feature.name != null) carFeatures.add(feature.name);
            }
        }

        findAvailableStreams();

        seenStreamNames = new HashSet<String>(prefs.getStringSet(PREF_SEEN, new HashSet<String>()));
        String savedOrder = prefs.getString(PREF_SELECTED_ORDER, null);
        if (savedOrder != null) {
            selectedOrder = new ArrayList<String>();
            if (!savedOrder.isEmpty()) selectedOrder.addAll(Arrays.asList(savedOrder.split(",")));
        } else if (prefs.contains(PREF_SELECTED)) {
            // saved by the earlier version: keep the selection, put it in default order
            selectedOrder = inDefaultOrder(prefs.getStringSet(PREF_SELECTED, new HashSet<String>()));
            saveSelection();
        } else {
            selectedOrder = autodetectSelection();   // first run
            saveSelection();
        }
        buildUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (audio != null) handler.post(refreshLoop);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(refreshLoop);
        finish();
    }

    // ---- streams and selection ---------------------------------------------------------------

    /** Every stream constant this build has, minus the ones this car doesn't answer for and the denied ones. */
    private void findAvailableStreams() {
        for (Map.Entry<String, Integer> constant : Audio.streamConstants().entrySet()) {
            String name = constant.getKey();
            int id = constant.getValue();
            if (rules.isDenied(name)) continue;
            int level = audio.getLevel(id);
            if (level < 0) continue;   // not on this car

            Stream stream = new Stream();
            stream.name = name;
            stream.id = id;
            stream.label = rules.labelFor(name);
            stream.pageIndex = rules.pageIndexFor(name);
            stream.level = level;
            int[] range = audio.getLevelRange(id);
            stream.minLevel = range[0];
            stream.maxLevel = range[1];
            availableStreams.add(stream);
            streamsById.put(id, stream);
            streamsByName.put(name, stream);
        }
    }

    private List<String> autodetectSelection() {
        Set<String> detected = new HashSet<String>();
        for (Stream stream : availableStreams) {
            if (rules.autodetect(stream.name, carFeatures, seenStreamNames)) detected.add(stream.name);
        }
        return inDefaultOrder(detected);
    }

    /** Sorted by position in default_order, then by name for streams it doesn't list. */
    private List<String> inDefaultOrder(Collection<String> names) {
        List<String> sorted = new ArrayList<String>(names);
        Collections.sort(sorted, new Comparator<String>() {
            public int compare(String a, String b) {
                int byDefault = rules.defaultOrderIndex(a) - rules.defaultOrderIndex(b);
                return byDefault != 0 ? byDefault : a.compareTo(b);
            }
        });
        return sorted;
    }

    private void saveSelection() {
        prefs.edit()
                .putString(PREF_SELECTED_ORDER, TextUtils.join(",", selectedOrder))
                .putStringSet(PREF_SEEN, new HashSet<String>(seenStreamNames))
                .apply();
    }

    /**
     * The streams shown on a page: the selected ones in the user's order, then (in Select streams
     * only) the unselected ones in default order.
     */
    private List<Stream> streamsOnPage(int pageIndex) {
        List<Stream> streams = new ArrayList<Stream>();
        for (String name : selectedOrder) {
            Stream stream = streamsByName.get(name);
            if (stream != null && stream.pageIndex == pageIndex) streams.add(stream);   // skips names this car lacks
        }
        if (selectMode) {
            List<String> unselected = new ArrayList<String>();
            for (Stream stream : availableStreams) {
                if (stream.pageIndex == pageIndex && !selectedOrder.contains(stream.name)) unselected.add(stream.name);
            }
            for (String name : inDefaultOrder(unselected)) streams.add(streamsByName.get(name));
        }
        return streams;
    }

    private boolean isBeep(Stream stream) {
        return stream.name.equals(rules.beepStreamName);
    }

    // ---- changing and reading levels ----------------------------------------------------------

    /** + (direction 1) or - (direction -1) on a stream's column. */
    private void changeLevel(Stream stream, int direction) {
        boolean beepIsOff = isBeep(stream) && stream.level == 0;
        int lowestBeepLevel = Math.max(stream.minLevel, 1);

        if (beepIsOff) {
            // beep is off (shown as 0): + turns it on at its lowest level, - does nothing
            if (direction > 0) {
                audio.setBeepOn(true);
                audio.setLevel(stream.id, lowestBeepLevel);
            }
        } else if (isBeep(stream) && direction < 0 && stream.level <= lowestBeepLevel) {
            // - at beep's lowest level turns beep off
            audio.setBeepOn(false);
        } else {
            int newLevel = Math.max(stream.minLevel, Math.min(stream.maxLevel, stream.level + direction));
            if (newLevel != stream.level) audio.setLevel(stream.id, newLevel);
        }
        refreshLevels();   // re-read everything: streams in one volume group can move together
    }

    /** The level to show: what the service says, or 0 for beep when beep is off. */
    private int readLevel(Stream stream) {
        if (isBeep(stream) && !audio.isBeepOn()) return 0;
        return audio.getLevel(stream.id);
    }

    /** Re-reads the levels and the playing stream, and updates the screen. */
    private void refreshLevels() {
        int newPlayingId = audio.getPlayingStreamId();

        // The first time a stream plays, select it once (the user can uncheck it after that)
        Stream playing = streamsById.get(newPlayingId);
        if (playing != null && !seenStreamNames.contains(playing.name)) {
            seenStreamNames.add(playing.name);
            if (!rules.isManualOnly(playing.name) && !selectedOrder.contains(playing.name)) {
                selectedOrder.add(playing.name);
            }
            saveSelection();
            if (!selectMode) showPage(currentPageIndex);
        }

        boolean playingChanged = newPlayingId != playingStreamId;
        playingStreamId = newPlayingId;

        for (Stream stream : availableStreams) {
            if (!selectMode && !selectedOrder.contains(stream.name)) continue;
            int level = readLevel(stream);
            if (level >= 0) stream.level = level;
            if (stream.levelText != null) {
                String text = String.valueOf(stream.level);
                if (!text.contentEquals(stream.levelText.getText())) stream.levelText.setText(text);
            }
            if (playingChanged && stream.column != null) styleColumn(stream);
        }
    }

    // ---- screen layout ------------------------------------------------------------------------

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(COLOR_BACKGROUND);

        // Top bar: title, then Autodetect (Select streams mode only) and Select streams / Done
        LinearLayout topBar = new LinearLayout(this);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(24), 0, dp(16), 0);
        topBar.setBackgroundColor(COLOR_PANEL);
        TextView title = makeText("Advanced " + getString(R.string.app_name), 28, COLOR_TEXT);
        topBar.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        autodetectButton = makeButton("Autodetect", new View.OnClickListener() {
            public void onClick(View view) { confirmAutodetect(); }
        });
        selectButton = makeButton("Select streams", new View.OnClickListener() {
            public void onClick(View view) {
                selectMode = !selectMode;
                showPageList();
            }
        });
        Button helpButton = makeButton("?", new View.OnClickListener() {
            public void onClick(View view) { showHelp(); }
        });
        topBar.addView(helpButton);
        topBar.addView(autodetectButton);
        topBar.addView(selectButton);
        root.addView(topBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(72)));

        // Body: page list on the left, the page's columns (or checklist) on the right
        LinearLayout body = new LinearLayout(this);
        ScrollView leftPanel = new ScrollView(this);
        leftPanel.setBackgroundColor(COLOR_PANEL);
        pageList = new LinearLayout(this);
        pageList.setOrientation(LinearLayout.VERTICAL);
        leftPanel.addView(pageList);
        body.addView(leftPanel, new LinearLayout.LayoutParams(dp(280), LinearLayout.LayoutParams.MATCH_PARENT));
        pageContent = new LinearLayout(this);
        body.addView(pageContent, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1));
        root.addView(body, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        setContentView(root);
        showPageList();
    }

    /** Fills the left panel with the pages that have streams, then shows one of them. */
    private void showPageList() {
        selectButton.setText(selectMode ? "Done" : "Select streams");
        autodetectButton.setVisibility(selectMode ? View.VISIBLE : View.GONE);
        pageList.removeAllViews();

        int firstNonEmptyPage = -1;
        for (int pageIndex = 0; pageIndex < rules.pageNames.size(); pageIndex++) {
            if (streamsOnPage(pageIndex).isEmpty()) continue;   // hide empty pages
            if (firstNonEmptyPage < 0) firstNonEmptyPage = pageIndex;

            final int clickedPage = pageIndex;
            TextView pageButton = makeText(rules.pageNames.get(pageIndex), 22, COLOR_TEXT);
            pageButton.setPadding(dp(28), dp(12), dp(12), dp(12));
            pageButton.setTag(pageIndex);
            pageButton.setOnClickListener(new View.OnClickListener() {
                public void onClick(View view) { showPage(clickedPage); }
            });
            pageList.addView(pageButton, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        if (firstNonEmptyPage < 0) {   // nothing selected anywhere
            pageContent.removeAllViews();
            return;
        }
        showPage(streamsOnPage(currentPageIndex).isEmpty() ? firstNonEmptyPage : currentPageIndex);
    }

    private void showPage(int pageIndex) {
        currentPageIndex = pageIndex;
        for (int i = 0; i < pageList.getChildCount(); i++) {
            View pageButton = pageList.getChildAt(i);
            boolean isCurrent = Integer.valueOf(pageIndex).equals(pageButton.getTag());
            pageButton.setBackgroundColor(isCurrent ? COLOR_SELECTED_PAGE : Color.TRANSPARENT);
        }

        for (Stream stream : availableStreams) {   // views from the previous page are gone
            stream.column = null;
            stream.levelText = null;
            stream.playingTag = null;
        }
        pageContent.removeAllViews();
        View page = selectMode ? buildChecklist(pageIndex) : buildColumns(pageIndex);
        pageContent.addView(page, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));
        refreshLevels();
    }

    /** One column per stream: name, +, NOW PLAYING tag, level, -. Scrolls sideways if needed. */
    private View buildColumns(int pageIndex) {
        HorizontalScrollView scroller = new HorizontalScrollView(this);
        LinearLayout row = new LinearLayout(this);
        row.setPadding(dp(12), dp(12), dp(12), dp(12));

        for (final Stream stream : streamsOnPage(pageIndex)) {
            LinearLayout column = new LinearLayout(this);
            column.setOrientation(LinearLayout.VERTICAL);
            column.setGravity(Gravity.CENTER_HORIZONTAL);
            column.setPadding(dp(8), dp(10), dp(8), dp(10));

            TextView name = makeText(stream.label, 20, COLOR_TEXT);
            name.setGravity(Gravity.CENTER);
            name.setMaxLines(2);
            column.addView(name, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(60)));

            column.addView(makeStepButton("+", stream, 1),
                    new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(72)));

            // Middle area between + and -: the number centered, NOW PLAYING floating at the top
            FrameLayout middle = new FrameLayout(this);
            
            stream.levelText = makeText(String.valueOf(stream.level), 40, COLOR_TEXT);
            stream.levelText.setGravity(Gravity.CENTER);
            stream.levelText.setTypeface(Typeface.DEFAULT_BOLD);
            stream.levelText.setIncludeFontPadding(false);
            middle.addView(stream.levelText, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));   // fills, text centered
            
            stream.playingTag = makeText("NOW PLAYING", 12, Color.WHITE);
            stream.playingTag.setTypeface(Typeface.DEFAULT_BOLD);
            FrameLayout.LayoutParams tagPosition = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            tagPosition.topMargin = dp(4);
            middle.addView(stream.playingTag, tagPosition);
            
            column.addView(middle, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

            Button minus = makeStepButton("−", stream, -1);
            minus.setPadding(0, dp(4), 0, 0);          // nudge the minus glyph down; tune 6–12
            column.addView(minus, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(72)));
            
            stream.column = column;
            styleColumn(stream);
            LinearLayout.LayoutParams columnSize = new LinearLayout.LayoutParams(dp(136), LinearLayout.LayoutParams.MATCH_PARENT);
            columnSize.setMargins(dp(6), 0, dp(6), 0);
            row.addView(column, columnSize);
        }
        scroller.addView(row, new HorizontalScrollView.LayoutParams(
                HorizontalScrollView.LayoutParams.WRAP_CONTENT, HorizontalScrollView.LayoutParams.MATCH_PARENT));
        return scroller;
    }

    /** The playing stream's column gets the accent outline and the NOW PLAYING tag. */
    private void styleColumn(Stream stream) {
        boolean isPlaying = stream.id == playingStreamId;
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(dp(10));
        background.setColor(isPlaying ? COLOR_PLAYING_COLUMN : COLOR_PANEL);
        if (isPlaying) background.setStroke(dp(3), COLOR_ACCENT);
        stream.column.setBackgroundDrawable(background);
        stream.playingTag.setVisibility(isPlaying ? View.VISIBLE : View.INVISIBLE);
    }

    /** Select streams: one tappable row per stream on the page, checked or not. */
    private View buildChecklist(int pageIndex) {
        ScrollView scroller = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(16), dp(12), dp(16), dp(12));

        for (final Stream stream : streamsOnPage(pageIndex)) {
            final TextView row = makeText("", 24, COLOR_TEXT);
            row.setPadding(dp(20), dp(18), dp(20), dp(18));
            styleChecklistRow(row, stream);
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View view) {
                    // unchecking removes it; checking appends it to the end (that's how the user reorders)
                    if (!selectedOrder.remove(stream.name)) selectedOrder.add(stream.name);
                    saveSelection();
                    styleChecklistRow(row, stream);
                }
            });
            LinearLayout.LayoutParams rowSize = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rowSize.setMargins(0, dp(4), 0, dp(4));
            list.addView(row, rowSize);
        }
        scroller.addView(list);
        return scroller;
    }

    /** "☑  FM radio   (FM)   #38", brighter when checked. */
    private void styleChecklistRow(TextView row, Stream stream) {
        boolean isChecked = selectedOrder.contains(stream.name);
        String constantName = stream.label.equals(stream.name) ? "" : "   (" + stream.name + ")";
        row.setText((isChecked ? "☑  " : "☐  ") + stream.label + constantName + "   #" + stream.id);
        row.setTextColor(isChecked ? COLOR_TEXT : COLOR_TEXT_DIM);
        row.setBackgroundColor(isChecked ? COLOR_CHECKED_ROW : COLOR_PANEL);
    }

    private void confirmAutodetect() {
        new AlertDialog.Builder(this)
                .setMessage("Reset the stream selection to what autodetect finds?")
                .setPositiveButton("Reset", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        selectedOrder = autodetectSelection();
                        saveSelection();
                        showPageList();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showError(String message) {
        TextView text = makeText(message, 24, COLOR_TEXT);
        text.setPadding(dp(32), dp(32), dp(32), dp(32));
        setContentView(text);
    }

    private void showHelp() {
        String version = "";
        try {
            version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) { }
    
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.app_name) + " " + version)
                .setMessage(
                        "Linked volumes\n"
                      + "Some streams share one volume on this car. Changing one changes the others; "
                      + "the numbers update to show it.\n\n"
                      + "Streams that aren't playing\n"
                      + "The new level is saved and used the next time that stream plays.\n\n"
                      + "Select streams\n"
                      + "Choose which streams appear. Unchecking and checking a stream again moves it "
                      + "to the end of its page.\n\n"
                      + "Autodetect\n"
                      + "Resets the selection to what this car supports.")
                .setPositiveButton("OK", null)
                .show();
    }

    // ---- small view helpers ---------------------------------------------------------------------

    private Button makeStepButton(String label, final Stream stream, final int direction) {
        Button button = makeButton(label, new View.OnClickListener() {
            public void onClick(View view) { changeLevel(stream, direction); }
        });
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 40);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPadding(0, 0, 0, 0);
        button.setIncludeFontPadding(false);
        button.setGravity(Gravity.CENTER);
        return button;
    }

    private Button makeButton(String label, View.OnClickListener onClick) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextColor(COLOR_TEXT);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPadding(dp(20), dp(8), dp(20), dp(8));
        button.setAllCaps(false);
        button.setOnClickListener(onClick);
        return button;
    }

    private TextView makeText(String text, int sizeSp, int color) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(color);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        return view;
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics());
    }
}