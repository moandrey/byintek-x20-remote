package com.byintekx20.irremote;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.hardware.ConsumerIrManager;
import android.media.AudioAttributes;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    private static final String PREFS_NAME = "byintek_x20_prefs";
    private static final String KEY_STATE = "state_json";
    private static final int DEFAULT_LAYOUT_VERSION = 1;

    private static final int REQ_EXPORT = 1001;
    private static final int REQ_IMPORT = 1002;

    private static final int DEFAULT_ADDR = 0xEF11;
    private static final int DEFAULT_NEC_MODE = 1; // Extended 16-bit NEC, LSB-first (0xEE11EF11)

    private static final int BG_DARK = 0xFF0D1117;
    private static final int BG_PANEL = 0xFF161B22;
    private static final int BORDER_PANEL = 0xFF30363D;
    private static final int TEXT_MAIN = 0xFFE6EDF3;
    private static final int TEXT_DIM = 0xFF8B949E;

    private static final int[] NEC_REPEAT_PATTERN = {9000, 2250, 560, 560};

    private static final String[] WIDTH_LABELS = {
            "1/4 (узкая)", "1/3 (обычная)", "1/2 (двойная)",
            "2/3", "3/4", "Полная ширина"
    };
    private static final int[] WIDTH_SPANS = {3, 4, 6, 8, 9, 12};

    private static final String[] COLOR_NAMES = {
            "Тёмно-серый (#1E242D)", "Стрелка (#28313D)", "Питание (#8B2635)",
            "Синий (#1F4A73)", "Зелёный (#1F5C45)", "Фиолетовый (#462E5C)",
            "Янтарный (#6B4C1F)", "Индиго (#2B355C)"
    };
    private static final String[] COLOR_HEXES = {
            "#1E242D", "#28313D", "#8B2635",
            "#1F4A73", "#1F5C45", "#462E5C",
            "#6B4C1F", "#2B355C"
    };

    private static final String[] VIB_LABELS = {
            "Выключено",
            "Короткий импульс (25 мс)",
            "Средний импульс (45 мс)",
            "Сильный импульс (70 мс)",
            "Системный клик (Haptic)"
    };

    private static class BtnConfig {
        String id;
        String label;
        int cmd;
        String addrOverride;
        int span;
        String colorHex;
        boolean repeatable;
        boolean isSpacer;
        String sub;
        String hint;

        BtnConfig(String id, String label, int cmd, int span, String colorHex,
                  boolean repeatable, String sub, String hint) {
            this.id = id;
            this.label = label;
            this.cmd = cmd & 0xFF;
            this.addrOverride = "";
            this.span = span;
            this.colorHex = colorHex;
            this.repeatable = repeatable;
            this.isSpacer = false;
            this.sub = sub;
            this.hint = hint;
        }

        static BtnConfig spacer(String id, int span) {
            BtnConfig b = new BtnConfig(id, "ПУСТО", 0x00, span, "#000000", false, "", "");
            b.isSpacer = true;
            return b;
        }

        int getEffectiveAddr(int globalAddr) {
            if (addrOverride != null && !addrOverride.trim().isEmpty()) {
                return parseHex(addrOverride, globalAddr) & 0xFFFF;
            }
            return globalAddr & 0xFFFF;
        }

        JSONObject toJson() throws Exception {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("spacer", isSpacer);
            o.put("label", label);
            o.put("cmd", String.format(Locale.US, "0x%02X", cmd & 0xFF));
            o.put("addrOverride", addrOverride == null ? "" : addrOverride);
            o.put("span", span);
            o.put("color", colorHex);
            o.put("repeatable", repeatable);
            o.put("sub", sub);
            o.put("hint", hint);
            return o;
        }

        static BtnConfig fromJson(JSONObject o) {
            if (o.optBoolean("spacer", false)) {
                return BtnConfig.spacer(
                        o.optString("id", "sp_" + System.currentTimeMillis()),
                        o.optInt("span", 4));
            }
            BtnConfig b = new BtnConfig(
                    o.optString("id", "btn_" + System.currentTimeMillis()),
                    o.optString("label", "BTN"),
                    parseHex(o.optString("cmd", "0x00"), 0),
                    o.optInt("span", 4),
                    o.optString("color", "#28313D"),
                    o.optBoolean("repeatable", false),
                    o.optString("sub", ""),
                    o.optString("hint", "")
            );
            b.addrOverride = o.optString("addrOverride", "");
            return b;
        }
    }

    // Settings
    private int globalAddress = DEFAULT_ADDR;
    private int necMode = DEFAULT_NEC_MODE;
    private int repeatDelayMs = 320;
    private int repeatMs = 140;
    private boolean repeatAsNecFrame = false;
    private int vibStrength = 2;
    private boolean showInfoBar = false;
    private int btnHeightDp = 72;
    private boolean editMode = false;

    private final List<BtnConfig> buttons = new ArrayList<>();

    // Hardware & threads
    private ConsumerIrManager irManager;
    private boolean hasIr = false;
    private Vibrator vibrator;
    private HandlerThread irThread;
    private Handler irHandler;
    private Handler uiHandler;

    // Repeat state
    private BtnConfig repeatingBtn = null;
    private View repeatingView = null;
    private final Runnable repeatRunnable = new Runnable() {
        @Override
        public void run() {
            BtnConfig b = repeatingBtn;
            if (b == null) return;
            transmitButton(b, true);
            triggerVibration(repeatingView, vibStrength, true);
            uiHandler.postDelayed(this, Math.max(80, repeatMs));
        }
    };

    private final Runnable clearTxBadge = new Runnable() {
        @Override
        public void run() {
            if (tvTxBadge != null) {
                tvTxBadge.setText(hasIr ? "IR OK" : "НЕТ ИК");
                tvTxBadge.setTextColor(hasIr ? TEXT_DIM : 0xFFD29922);
            }
        }
    };

    // UI references
    private LinearLayout displayPanel;
    private TextView tvDisplayTitle;
    private TextView tvDisplayHint;
    private TextView tvTxBadge;
    private TextView tvEditToggle;
    private LinearLayout editToolbar;
    private LinearLayout gridContainer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            getWindow().setStatusBarColor(BG_DARK);
            getWindow().setNavigationBarColor(BG_DARK);
        }

        irManager = (ConsumerIrManager) getSystemService(CONSUMER_IR_SERVICE);
        hasIr = irManager != null && irManager.hasIrEmitter();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibratorManager vm = (VibratorManager) getSystemService(VIBRATOR_MANAGER_SERVICE);
            if (vm != null) vibrator = vm.getDefaultVibrator();
        } else {
            vibrator = getLegacyVibrator();
        }

        irThread = new HandlerThread("IR_TX");
        irThread.start();
        irHandler = new Handler(irThread.getLooper());
        uiHandler = new Handler(Looper.getMainLooper());

        loadState();
        buildUi();
        updateEditUi();
        renderGrid();
    }

    @SuppressWarnings("deprecation")
    private Vibrator getLegacyVibrator() {
        return (Vibrator) getSystemService(VIBRATOR_SERVICE);
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopRepeat();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        stopRepeat();
        uiHandler.removeCallbacksAndMessages(null);
        if (irThread != null) irThread.quitSafely();
    }

    private void buildUi() {
        final LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG_DARK);
        root.setPadding(dp(10), dp(10), dp(10), dp(10));

        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int top, bottom, left, right;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                android.graphics.Insets sb = insets.getInsets(WindowInsets.Type.systemBars());
                top = sb.top;
                bottom = sb.bottom;
                left = sb.left;
                right = sb.right;
            } else {
                top = getInsetTopLegacy(insets);
                bottom = getInsetBottomLegacy(insets);
                left = getInsetLeftLegacy(insets);
                right = getInsetRightLegacy(insets);
            }
            v.setPadding(left + dp(10), top + dp(8), right + dp(10), bottom + dp(8));
            return insets;
        });

        // Header bar: Title + Edit lock + Settings
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvTitle = new TextView(this);
        tvTitle.setText("BYINTEK X20");
        tvTitle.setTextColor(TEXT_MAIN);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setLetterSpacing(0.06f);
        tvTitle.setSingleLine(true);
        tvTitle.setPadding(dp(4), 0, dp(8), 0);
        header.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvEditToggle = makeChipButton("🔒", 0xFF1F2630, TEXT_MAIN);
        tvEditToggle.setOnClickListener(v -> {
            stopRepeat();
            editMode = !editMode;
            updateEditUi();
            renderGrid();
            triggerVibration(v, vibStrength, false);
        });
        LinearLayout.LayoutParams editLp = new LinearLayout.LayoutParams(
                dp(44), ViewGroup.LayoutParams.WRAP_CONTENT);
        editLp.rightMargin = dp(6);
        header.addView(tvEditToggle, editLp);

        TextView btnCfg = makeChipButton("⚙", 0xFF1F2630, TEXT_MAIN);
        btnCfg.setOnClickListener(v -> showSettingsDialog());
        LinearLayout.LayoutParams cfgLp = new LinearLayout.LayoutParams(
                dp(44), ViewGroup.LayoutParams.WRAP_CONTENT);
        header.addView(btnCfg, cfgLp);

        LinearLayout.LayoutParams headLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        headLp.bottomMargin = dp(10);
        root.addView(header, headLp);

        // Info readout panel (hidden by default, toggleable in Settings, always shown in Edit mode)
        displayPanel = new LinearLayout(this);
        displayPanel.setOrientation(LinearLayout.VERTICAL);
        displayPanel.setBackground(makeRounded(BG_PANEL, BORDER_PANEL, 14, 1));
        displayPanel.setPadding(dp(12), dp(10), dp(12), dp(10));

        LinearLayout dispTop = new LinearLayout(this);
        dispTop.setOrientation(LinearLayout.HORIZONTAL);
        dispTop.setGravity(Gravity.CENTER_VERTICAL);

        tvDisplayTitle = new TextView(this);
        tvDisplayTitle.setText("BYINTEK X20 • ИК-пульт");
        tvDisplayTitle.setTextColor(TEXT_MAIN);
        tvDisplayTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tvDisplayTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvDisplayTitle.setSingleLine(true);
        tvDisplayTitle.setEllipsize(TextUtils.TruncateAt.END);
        dispTop.addView(tvDisplayTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvTxBadge = new TextView(this);
        tvTxBadge.setText(hasIr ? "IR OK" : "НЕТ ИК");
        tvTxBadge.setTextColor(hasIr ? TEXT_DIM : 0xFFD29922);
        tvTxBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tvTxBadge.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tvTxBadge.setPadding(dp(8), dp(2), dp(2), dp(2));
        dispTop.addView(tvTxBadge);

        displayPanel.addView(dispTop);

        tvDisplayHint = new TextView(this);
        tvDisplayHint.setText(hasIr
                ? "Расширенный NEC • Addr 0xEF11"
                : "В этом устройстве не найден ИК-передатчик");
        tvDisplayHint.setTextColor(TEXT_DIM);
        tvDisplayHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvDisplayHint.setPadding(0, dp(4), 0, 0);
        displayPanel.addView(tvDisplayHint);

        LinearLayout.LayoutParams dispLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dispLp.bottomMargin = dp(10);
        root.addView(displayPanel, dispLp);

        // Edit mode helper bar
        editToolbar = new LinearLayout(this);
        editToolbar.setOrientation(LinearLayout.HORIZONTAL);
        editToolbar.setVisibility(View.GONE);
        editToolbar.setPadding(dp(2), 0, dp(2), dp(8));

        TextView bAdd = makeSmallAction("+ Кнопка", 0xFF1F5C45);
        bAdd.setOnClickListener(v -> addNewButton());
        TextView bAddSpace = makeSmallAction("+ Пусто", 0xFF28313D);
        bAddSpace.setOnClickListener(v -> addNewSpacer());
        TextView bExp = makeSmallAction("Экспорт", 0xFF1F4A73);
        bExp.setOnClickListener(v -> startExport());
        TextView bImp = makeSmallAction("Импорт", 0xFF1F4A73);
        bImp.setOnClickListener(v -> startImport());
        TextView bRst = makeSmallAction("Сброс", 0xFF8B2635);
        bRst.setOnClickListener(v -> confirmReset());

        editToolbar.addView(bAdd, weightedMargin(1.1f, 3));
        editToolbar.addView(bAddSpace, weightedMargin(1f, 3));
        editToolbar.addView(bExp, weightedMargin(1f, 3));
        editToolbar.addView(bImp, weightedMargin(1f, 3));
        editToolbar.addView(bRst, weightedMargin(0.9f, 0));
        root.addView(editToolbar);

        // Scrollable buttons grid
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(false);

        gridContainer = new LinearLayout(this);
        gridContainer.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(gridContainer, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }

    @SuppressWarnings("deprecation")
    private int getInsetTopLegacy(WindowInsets i) {
        return i.getSystemWindowInsetTop();
    }

    @SuppressWarnings("deprecation")
    private int getInsetBottomLegacy(WindowInsets i) {
        return i.getSystemWindowInsetBottom();
    }

    @SuppressWarnings("deprecation")
    private int getInsetLeftLegacy(WindowInsets i) {
        return i.getSystemWindowInsetLeft();
    }

    @SuppressWarnings("deprecation")
    private int getInsetRightLegacy(WindowInsets i) {
        return i.getSystemWindowInsetRight();
    }

    private void updateDisplayVisibility() {
        if (displayPanel != null) {
            displayPanel.setVisibility((showInfoBar || editMode) ? View.VISIBLE : View.GONE);
        }
    }

    private void updateEditUi() {
        if (editMode) {
            tvEditToggle.setText("✏️");
            tvEditToggle.setBackground(makeRounded(0xFF1F4A73, 0xFF58A6FF, 10, 1));
            editToolbar.setVisibility(View.VISIBLE);
            tvDisplayTitle.setText("РЕЖИМ РЕДАКТИРОВАНИЯ");
            tvDisplayHint.setText("Тап — править / ширина • Удержать и тянуть — поменять местами");
        } else {
            tvEditToggle.setText("🔒");
            tvEditToggle.setBackground(makeRounded(0xFF1F2630, BORDER_PANEL, 10, 1));
            editToolbar.setVisibility(View.GONE);
            tvDisplayTitle.setText("BYINTEK X20 • ИК-пульт");
            tvDisplayHint.setText(hasIr
                    ? String.format(Locale.US, "Расширенный NEC • Addr 0x%04X", globalAddress)
                    : "В этом устройстве не найден ИК-передатчик");
        }
        updateDisplayVisibility();
    }

    private void renderGrid() {
        gridContainer.removeAllViews();

        LinearLayout row = null;
        int used = 0;

        for (int i = 0; i < buttons.size(); i++) {
            BtnConfig b = buttons.get(i);
            int span = Math.max(2, Math.min(12, b.span));
            if (row == null || used + span > 12) {
                if (row != null && used < 12) {
                    addRowFill(row, 12 - used);
                }
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setWeightSum(12f);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = dp(8);
                gridContainer.addView(row, rlp);
                used = 0;
            }
            if (b.isSpacer) {
                row.addView(createSpacerView(b, i, span));
            } else {
                row.addView(createButtonView(b, i, span));
            }
            used += span;
        }
        if (row != null && used < 12) {
            addRowFill(row, 12 - used);
        }
    }

    private void addRowFill(LinearLayout row, int weight) {
        View sp = new View(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(btnHeightDp), weight);
        lp.setMargins(dp(4), 0, dp(4), 0);
        row.addView(sp, lp);
    }

    private View createSpacerView(final BtnConfig b, final int index, int span) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(btnHeightDp), span);
        lp.setMargins(dp(4), 0, dp(4), 0);

        if (!editMode) {
            View empty = new View(this);
            empty.setVisibility(View.INVISIBLE);
            empty.setLayoutParams(lp);
            return empty;
        }

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackground(makeSpacerEditBg());
        box.setHapticFeedbackEnabled(true);

        TextView t = new TextView(this);
        t.setText("ПУСТО");
        t.setTextColor(TEXT_DIM);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        box.addView(t);

        TextView w = new TextView(this);
        w.setText(getShortSpanLabel(span));
        w.setTextColor(0xFF6E7681);
        w.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        w.setGravity(Gravity.CENTER);
        box.addView(w);

        box.setOnClickListener(v -> showEditSpacerDialog(index));
        attachDragAndSwap(box, index);

        box.setLayoutParams(lp);
        return box;
    }

    private View createButtonView(final BtnConfig b, final int index, int span) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(4), dp(4), dp(4), dp(4));
        box.setHapticFeedbackEnabled(true);

        int baseColor = safeParseColor(b.colorHex, 0xFF28313D);
        box.setBackground(makeButtonBg(baseColor, editMode));

        TextView title = new TextView(this);
        title.setText(b.label);
        title.setTextColor(TEXT_MAIN);
        boolean symbolOnly = b.label.equals("▲") || b.label.equals("▼")
                || b.label.equals("◀") || b.label.equals("▶")
                || b.label.equals("+") || b.label.equals("−");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, symbolOnly ? 22 : (span >= 6 ? 17 : 15));
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(title);

        if (editMode) {
            TextView codeTv = new TextView(this);
            codeTv.setText(String.format(Locale.US, "0x%02X%s", b.cmd & 0xFF, b.repeatable ? " ↻" : ""));
            codeTv.setTextColor(0xFFC9D1D9);
            codeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            codeTv.setTypeface(Typeface.MONOSPACE);
            codeTv.setGravity(Gravity.CENTER);
            box.addView(codeTv);
        } else if (b.sub != null && !b.sub.trim().isEmpty()) {
            TextView subTv = new TextView(this);
            subTv.setText(b.sub);
            subTv.setTextColor(0xFFD0D7DE);
            subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            subTv.setGravity(Gravity.CENTER);
            subTv.setSingleLine(true);
            subTv.setEllipsize(TextUtils.TruncateAt.END);
            subTv.setPadding(0, dp(2), 0, 0);
            box.addView(subTv);
        }

        if (editMode) {
            box.setOnClickListener(v -> showEditButtonDialog(index));
            attachDragAndSwap(box, index);
        } else if (b.repeatable) {
            box.setOnTouchListener((v, event) -> {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        if (v.getParent() != null) {
                            v.getParent().requestDisallowInterceptTouchEvent(true);
                        }
                        v.setPressed(true);
                        startRepeat(v, b);
                        return true;
                    case MotionEvent.ACTION_UP:
                        v.setPressed(false);
                        stopRepeat();
                        v.performClick();
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        v.setPressed(false);
                        stopRepeat();
                        return true;
                    default:
                        return false;
                }
            });
        } else {
            box.setOnClickListener(v -> {
                updateDisplayForButton(b);
                triggerVibration(v, vibStrength, false);
                transmitButton(b, false);
            });
        }

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(btnHeightDp), span);
        lp.setMargins(dp(4), 0, dp(4), 0);
        box.setLayoutParams(lp);
        return box;
    }

    private void attachDragAndSwap(View view, final int index) {
        view.setOnLongClickListener(v -> {
            ClipData data = ClipData.newPlainText("btn", String.valueOf(index));
            v.startDragAndDrop(data, new View.DragShadowBuilder(v), index, 0);
            triggerVibration(v, vibStrength, false);
            return true;
        });
        view.setOnDragListener((v, event) -> {
            Object state = event.getLocalState();
            if (!(state instanceof Integer)) return false;
            switch (event.getAction()) {
                case DragEvent.ACTION_DRAG_STARTED:
                    return true;
                case DragEvent.ACTION_DRAG_ENTERED:
                    v.setAlpha(0.55f);
                    return true;
                case DragEvent.ACTION_DRAG_EXITED:
                    v.setAlpha(1.0f);
                    return true;
                case DragEvent.ACTION_DROP:
                    v.setAlpha(1.0f);
                    int from = (Integer) state;
                    if (from >= 0 && from < buttons.size() && index >= 0 && index < buttons.size() && index != from) {
                        Collections.swap(buttons, from, index);
                        saveState();
                        renderGrid();
                    }
                    return true;
                case DragEvent.ACTION_DRAG_ENDED:
                    v.setAlpha(1.0f);
                    return true;
                default:
                    return false;
            }
        });
    }

    private void startRepeat(View source, BtnConfig b) {
        stopRepeat();
        repeatingBtn = b;
        repeatingView = source;
        updateDisplayForButton(b);
        triggerVibration(source, vibStrength, false);
        transmitButton(b, false);
        uiHandler.postDelayed(repeatRunnable, Math.max(150, repeatDelayMs));
    }

    private void stopRepeat() {
        repeatingBtn = null;
        repeatingView = null;
        if (uiHandler != null) uiHandler.removeCallbacks(repeatRunnable);
    }

    private void updateDisplayForButton(BtnConfig b) {
        if (!showInfoBar && !editMode) return;

        int addr = b.getEffectiveAddr(globalAddress);
        String codeInfo = String.format(Locale.US, " • Addr 0x%04X • Cmd 0x%02X", addr, b.cmd & 0xFF);
        tvDisplayTitle.setText(b.label + codeInfo);
        String hint = (b.hint != null && !b.hint.trim().isEmpty()) ? b.hint : b.sub;
        if (hint == null || hint.trim().isEmpty()) hint = "Команда отправлена";
        tvDisplayHint.setText(hint);

        uiHandler.removeCallbacks(clearTxBadge);
        if (hasIr) {
            tvTxBadge.setText("TX ●");
            tvTxBadge.setTextColor(0xFF3FB950);
            uiHandler.postDelayed(clearTxBadge, 240);
        } else {
            tvTxBadge.setText("НЕТ ИК");
            tvTxBadge.setTextColor(0xFFD29922);
        }
    }

    private void transmitButton(BtnConfig b, boolean isRepeat) {
        if (!hasIr || irManager == null || b.isSpacer) return;
        final int addr = b.getEffectiveAddr(globalAddress);
        final int cmd = b.cmd & 0xFF;
        final int mode = necMode;
        final int[] pattern = (isRepeat && repeatAsNecFrame)
                ? NEC_REPEAT_PATTERN
                : buildNecPattern(addr, cmd, mode);

        irHandler.post(() -> {
            try {
                irManager.transmit(38000, pattern);
            } catch (Exception ignored) {
            }
        });
    }

    private int[] buildNecPattern(int addr, int cmd, int mode) {
        int b0, b1, b2, b3;
        boolean lsbFirst = (mode == 0 || mode == 1);
        int addrLo = addr & 0xFF;
        int addrHi = (addr >> 8) & 0xFF;
        int c = cmd & 0xFF;
        int cInv = (~c) & 0xFF;

        switch (mode) {
            case 1: // Extended 16-bit NEC, LSB-first (0xEF11 + cmd 0x11 -> 0xEE11EF11)
                b0 = addrLo;
                b1 = addrHi;
                b2 = c;
                b3 = cInv;
                break;
            case 2: // Standard 8-bit NEC, MSB-first
                b0 = addrLo;
                b1 = (~addrLo) & 0xFF;
                b2 = c;
                b3 = cInv;
                break;
            case 3: // Extended 16-bit NEC, MSB-first
                b0 = addrHi;
                b1 = addrLo;
                b2 = c;
                b3 = cInv;
                break;
            default: // Standard 8-bit NEC, LSB-first
                b0 = addrLo;
                b1 = (~addrLo) & 0xFF;
                b2 = c;
                b3 = cInv;
                break;
        }

        int[] p = new int[68];
        int pos = 0;
        p[pos++] = 9000;
        p[pos++] = 4500;
        pos = appendByte(p, pos, b0, lsbFirst);
        pos = appendByte(p, pos, b1, lsbFirst);
        pos = appendByte(p, pos, b2, lsbFirst);
        pos = appendByte(p, pos, b3, lsbFirst);
        p[pos++] = 560;
        p[pos] = 560;
        return p;
    }

    private int appendByte(int[] p, int pos, int val, boolean lsbFirst) {
        for (int i = 0; i < 8; i++) {
            int bit = lsbFirst ? ((val >> i) & 1) : ((val >> (7 - i)) & 1);
            p[pos++] = 560;
            p[pos++] = (bit == 1) ? 1690 : 560;
        }
        return pos;
    }

    private void triggerVibration(View source, int strength, boolean isRepeat) {
        if (strength <= 0) return;

        if (strength == 4) {
            if (source != null) {
                source.setHapticFeedbackEnabled(true);
                source.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            }
            return;
        }

        if (vibrator == null || !vibrator.hasVibrator()) return;
        int ms = (strength == 1) ? 25 : (strength == 3 ? 70 : 45);
        if (isRepeat) ms = Math.max(15, ms / 2);

        try {
            int amp = vibrator.hasAmplitudeControl() ? 255 : VibrationEffect.DEFAULT_AMPLITUDE;
            VibrationEffect effect = VibrationEffect.createOneShot(ms, amp);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                VibrationAttributes attrs = new VibrationAttributes.Builder()
                        .setUsage(VibrationAttributes.USAGE_TOUCH)
                        .build();
                vibrator.vibrate(effect, attrs);
            } else {
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .build();
                vibrator.vibrate(effect, attrs);
            }
        } catch (Exception ignored) {
        }
    }

    private void performTestVibration(View source, int strength) {
        if (strength <= 0) {
            Toast.makeText(this, "Сначала выберите режим вибрации", Toast.LENGTH_SHORT).show();
            return;
        }
        if (strength == 4) {
            source.setHapticFeedbackEnabled(true);
            boolean ok = source.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            Toast.makeText(this, ok
                    ? "Системный клик отправлен. Если тихо — включи «Тактильный отклик» в настройках телефона"
                    : "Система отклонила отклик (проверь настройки вибрации телефона)", Toast.LENGTH_LONG).show();
            return;
        }
        if (vibrator == null || !vibrator.hasVibrator()) {
            Toast.makeText(this, "Вибромотор не найден системой", Toast.LENGTH_LONG).show();
            return;
        }
        triggerVibration(source, strength, false);
        int ms = (strength == 1) ? 25 : (strength == 3 ? 70 : 45);
        Toast.makeText(this, "Импульс " + ms + " мс отправлен", Toast.LENGTH_SHORT).show();
    }

    // ---------- Dialogs ----------

    private void addNewButton() {
        BtnConfig b = new BtnConfig(
                "custom_" + System.currentTimeMillis(),
                "NEW", 0x00, 4, "#28313D", false, "", "Пользовательская кнопка");
        buttons.add(b);
        saveState();
        renderGrid();
        showEditButtonDialog(buttons.size() - 1);
    }

    private void addNewSpacer() {
        buttons.add(BtnConfig.spacer("sp_" + System.currentTimeMillis(), 4));
        saveState();
        renderGrid();
        showEditSpacerDialog(buttons.size() - 1);
    }

    private void showEditSpacerDialog(final int index) {
        if (index < 0 || index >= buttons.size()) return;
        final BtnConfig b = buttons.get(index);

        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(18), dp(10), dp(18), dp(6));

        addLabel(form, "Ширина пустой области");
        final Spinner spWidth = new Spinner(this);
        spWidth.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, WIDTH_LABELS));
        int wSel = 1;
        for (int i = 0; i < WIDTH_SPANS.length; i++) {
            if (WIDTH_SPANS[i] == b.span) {
                wSel = i;
                break;
            }
        }
        spWidth.setSelection(wSel);
        form.addView(spWidth);

        LinearLayout mvRow = new LinearLayout(this);
        mvRow.setOrientation(LinearLayout.HORIZONTAL);
        mvRow.setPadding(0, dp(14), 0, dp(4));
        TextView mvLeft = makeSmallAction("← Поменять с левой", 0xFF28313D);
        TextView mvRight = makeSmallAction("Поменять с правой →", 0xFF28313D);
        mvRow.addView(mvLeft, weightedMargin(1f, 6));
        mvRow.addView(mvRight, weightedMargin(1f, 0));
        form.addView(mvRow);

        AlertDialog dialog = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Пустая область")
                .setView(form)
                .setPositiveButton("Сохранить", (d, w) -> {
                    b.span = WIDTH_SPANS[spWidth.getSelectedItemPosition()];
                    saveState();
                    renderGrid();
                })
                .setNegativeButton("Отмена", null)
                .setNeutralButton("Удалить", (d, w) -> {
                    buttons.remove(index);
                    saveState();
                    renderGrid();
                })
                .create();

        mvLeft.setOnClickListener(v -> {
            if (index > 0) {
                Collections.swap(buttons, index, index - 1);
                saveState();
                renderGrid();
                dialog.dismiss();
            }
        });
        mvRight.setOnClickListener(v -> {
            if (index < buttons.size() - 1) {
                Collections.swap(buttons, index, index + 1);
                saveState();
                renderGrid();
                dialog.dismiss();
            }
        });

        dialog.show();
    }

    private void showEditButtonDialog(final int index) {
        if (index < 0 || index >= buttons.size()) return;
        final BtnConfig b = buttons.get(index);

        ScrollView sv = new ScrollView(this);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(18), dp(10), dp(18), dp(6));
        sv.addView(form);

        final EditText etLabel = addField(form, "Название на кнопке", b.label, InputType.TYPE_CLASS_TEXT);
        final EditText etCmd = addField(form, "HEX-код команды (например 0x1D)",
                String.format(Locale.US, "0x%02X", b.cmd & 0xFF), InputType.TYPE_CLASS_TEXT);
        final EditText etAddr = addField(form, "Свой адрес (пусто = общий 0x" +
                String.format(Locale.US, "%04X", globalAddress) + ")", b.addrOverride, InputType.TYPE_CLASS_TEXT);

        addLabel(form, "Ширина кнопки");
        final Spinner spWidth = new Spinner(this);
        spWidth.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, WIDTH_LABELS));
        int wSel = 1;
        for (int i = 0; i < WIDTH_SPANS.length; i++) {
            if (WIDTH_SPANS[i] == b.span) {
                wSel = i;
                break;
            }
        }
        spWidth.setSelection(wSel);
        form.addView(spWidth);

        addLabel(form, "Цвет кнопки");
        final Spinner spColor = new Spinner(this);
        spColor.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, COLOR_NAMES));
        int cSel = 0;
        for (int i = 0; i < COLOR_HEXES.length; i++) {
            if (COLOR_HEXES[i].equalsIgnoreCase(b.colorHex)) {
                cSel = i;
                break;
            }
        }
        spColor.setSelection(cSel);
        form.addView(spColor);

        final EditText etColor = addField(form, "Свой цвет HEX (необязательно, #RRGGBB)", b.colorHex, InputType.TYPE_CLASS_TEXT);
        final String initialPreset = COLOR_HEXES[cSel];

        final CheckBox cbRep = new CheckBox(this);
        cbRep.setText("Повтор при удержании (громкость, фокус, стрелки)");
        cbRep.setChecked(b.repeatable);
        cbRep.setPadding(0, dp(8), 0, dp(8));
        form.addView(cbRep);

        final EditText etSub = addField(form, "Короткая подпись на кнопке", b.sub, InputType.TYPE_CLASS_TEXT);
        final EditText etHint = addField(form, "Описание для верхней инфо-строки",
                b.hint, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);

        LinearLayout mvRow = new LinearLayout(this);
        mvRow.setOrientation(LinearLayout.HORIZONTAL);
        mvRow.setPadding(0, dp(10), 0, dp(4));
        TextView mvLeft = makeSmallAction("← Поменять с левой", 0xFF28313D);
        TextView mvRight = makeSmallAction("Поменять с правой →", 0xFF28313D);
        mvRow.addView(mvLeft, weightedMargin(1f, 6));
        mvRow.addView(mvRight, weightedMargin(1f, 0));
        form.addView(mvRow);

        AlertDialog dialog = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Кнопка: " + b.label)
                .setView(sv)
                .setPositiveButton("Сохранить", (d, w) -> {
                    b.label = etLabel.getText().toString().trim();
                    if (b.label.isEmpty()) b.label = "BTN";
                    b.cmd = parseHex(etCmd.getText().toString(), b.cmd) & 0xFF;
                    b.addrOverride = etAddr.getText().toString().trim();
                    b.span = WIDTH_SPANS[spWidth.getSelectedItemPosition()];

                    String chosenPreset = COLOR_HEXES[spColor.getSelectedItemPosition()];
                    String typedColor = etColor.getText().toString().trim();
                    if (!typedColor.isEmpty() && !typedColor.equalsIgnoreCase(b.colorHex)) {
                        b.colorHex = typedColor;
                    } else if (!chosenPreset.equalsIgnoreCase(initialPreset)) {
                        b.colorHex = chosenPreset;
                    }
                    b.repeatable = cbRep.isChecked();
                    b.sub = etSub.getText().toString();
                    b.hint = etHint.getText().toString();
                    saveState();
                    renderGrid();
                })
                .setNegativeButton("Отмена", null)
                .setNeutralButton("Удалить", (d, w) -> confirmDelete(index))
                .create();

        mvLeft.setOnClickListener(v -> {
            if (index > 0) {
                Collections.swap(buttons, index, index - 1);
                saveState();
                renderGrid();
                dialog.dismiss();
            }
        });
        mvRight.setOnClickListener(v -> {
            if (index < buttons.size() - 1) {
                Collections.swap(buttons, index, index + 1);
                saveState();
                renderGrid();
                dialog.dismiss();
            }
        });

        dialog.show();
    }

    private void confirmDelete(final int index) {
        if (index < 0 || index >= buttons.size()) return;
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Удалить кнопку «" + buttons.get(index).label + "»?")
                .setPositiveButton("Удалить", (d, w) -> {
                    buttons.remove(index);
                    saveState();
                    renderGrid();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void confirmReset() {
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Сбросить раскладку и коды?")
                .setMessage("Вернутся заводские кнопки BYINTEK X20 (расширенный NEC, адрес 0xEF11).")
                .setPositiveButton("Сбросить", (d, w) -> {
                    globalAddress = DEFAULT_ADDR;
                    necMode = DEFAULT_NEC_MODE;
                    repeatDelayMs = 320;
                    repeatMs = 140;
                    repeatAsNecFrame = false;
                    vibStrength = 2;
                    showInfoBar = false;
                    btnHeightDp = 72;
                    loadDefaults();
                    saveState();
                    updateDisplayVisibility();
                    renderGrid();
                    Toast.makeText(this, "Сброшено по умолчанию", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showSettingsDialog() {
        ScrollView sv = new ScrollView(this);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(18), dp(10), dp(18), dp(6));
        sv.addView(form);

        final CheckBox cbInfo = new CheckBox(this);
        cbInfo.setText("Показывать верхнюю инфо-строку (код и описание)");
        cbInfo.setChecked(showInfoBar);
        cbInfo.setPadding(0, dp(4), 0, dp(8));
        form.addView(cbInfo);

        addLabel(form, "Виброотклик при нажатии");
        final Spinner spVib = new Spinner(this);
        spVib.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, VIB_LABELS));
        spVib.setSelection(Math.max(0, Math.min(VIB_LABELS.length - 1, vibStrength)));
        form.addView(spVib);

        TextView btnTestVib = makeSmallAction("Проверить вибро", 0xFF1F4A73);
        btnTestVib.setOnClickListener(v -> performTestVibration(v, spVib.getSelectedItemPosition()));
        LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tvLp.topMargin = dp(6);
        tvLp.bottomMargin = dp(8);
        form.addView(btnTestVib, tvLp);

        final EditText etAddr = addField(form, "Общий адрес пульта (HEX)",
                String.format(Locale.US, "0x%04X", globalAddress), InputType.TYPE_CLASS_TEXT);

        addLabel(form, "Формат посылки NEC");
        String[] modes = {
                "Стандарт NEC (8 бит + ~адрес, LSB)",
                "Расшир. NEC (16 бит lo/hi, LSB) [BYINTEK X20]",
                "Стандарт NEC (8 бит + ~адрес, MSB)",
                "Расшир. NEC (16 бит hi/lo, MSB)"
        };
        final Spinner spMode = new Spinner(this);
        spMode.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, modes));
        spMode.setSelection(Math.max(0, Math.min(3, necMode)));
        form.addView(spMode);

        final EditText etDelay = addField(form, "Пауза перед повтором, мс",
                String.valueOf(repeatDelayMs), InputType.TYPE_CLASS_NUMBER);
        final EditText etRepeat = addField(form, "Интервал повтора при удержании, мс",
                String.valueOf(repeatMs), InputType.TYPE_CLASS_NUMBER);

        final CheckBox cbNecRep = new CheckBox(this);
        cbNecRep.setText("Удержание: короткий кадр NEC Repeat (выкл = полный кадр)");
        cbNecRep.setChecked(repeatAsNecFrame);
        cbNecRep.setPadding(0, dp(8), 0, dp(4));
        form.addView(cbNecRep);

        addLabel(form, "Высота кнопок");
        String[] hLabels = {"Компактные (58 dp)", "Обычные (66 dp)", "Крупные (72 dp)", "Огромные (84 dp)"};
        int[] hVals = {58, 66, 72, 84};
        final Spinner spHeight = new Spinner(this);
        spHeight.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, hLabels));
        int hSel = 2;
        for (int i = 0; i < hVals.length; i++) {
            if (hVals[i] == btnHeightDp) hSel = i;
        }
        spHeight.setSelection(hSel);
        form.addView(spHeight);

        TextView irInfo = new TextView(this);
        irInfo.setPadding(0, dp(10), 0, dp(4));
        irInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        irInfo.setTextColor(hasIr ? 0xFF3FB950 : 0xFFD29922);
        if (hasIr && irManager != null) {
            StringBuilder sb = new StringBuilder("ИК-передатчик найден. Диапазоны: ");
            try {
                ConsumerIrManager.CarrierFrequencyRange[] ranges = irManager.getCarrierFrequencies();
                if (ranges != null) {
                    for (int i = 0; i < ranges.length; i++) {
                        if (i > 0) sb.append(", ");
                        sb.append(ranges[i].getMinFrequency() / 1000).append("-")
                                .append(ranges[i].getMaxFrequency() / 1000).append(" кГц");
                    }
                }
            } catch (Exception e) {
                sb.append("38 кГц");
            }
            irInfo.setText(sb.toString());
        } else {
            irInfo.setText("ИК-передатчик на этом устройстве не обнаружен.");
        }
        form.addView(irInfo);

        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Настройки BYINTEK X20")
                .setView(sv)
                .setPositiveButton("Сохранить", (d, w) -> {
                    showInfoBar = cbInfo.isChecked();
                    vibStrength = spVib.getSelectedItemPosition();
                    globalAddress = parseHex(etAddr.getText().toString(), globalAddress) & 0xFFFF;
                    necMode = spMode.getSelectedItemPosition();
                    try {
                        int del = Integer.parseInt(etDelay.getText().toString().trim());
                        repeatDelayMs = Math.max(150, Math.min(1000, del));
                    } catch (Exception ignored) {
                    }
                    try {
                        int r = Integer.parseInt(etRepeat.getText().toString().trim());
                        repeatMs = Math.max(80, Math.min(1000, r));
                    } catch (Exception ignored) {
                    }
                    repeatAsNecFrame = cbNecRep.isChecked();
                    btnHeightDp = hVals[spHeight.getSelectedItemPosition()];
                    saveState();
                    updateDisplayVisibility();
                    renderGrid();
                })
                .setNegativeButton("Закрыть", null)
                .setNeutralButton("Экспорт JSON", (d, w) -> startExport())
                .show();
    }

    // ---------- Export / Import JSON ----------

    private void startExport() {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/json");
        i.putExtra(Intent.EXTRA_TITLE, "byintek_x20_remote.json");
        startActivityForResult(i, REQ_EXPORT);
    }

    private void startImport() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, REQ_IMPORT);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();

        if (requestCode == REQ_EXPORT) {
            try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                if (os != null) {
                    os.write(serializeState().toString(2).getBytes(StandardCharsets.UTF_8));
                    Toast.makeText(this, "Раскладка сохранена", Toast.LENGTH_SHORT).show();
                }
            } catch (Exception e) {
                Toast.makeText(this, "Ошибка сохранения: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_IMPORT) {
            try (InputStream is = getContentResolver().openInputStream(uri)) {
                if (is != null) {
                    BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line).append('\n');
                    if (deserializeState(sb.toString())) {
                        saveState();
                        updateDisplayVisibility();
                        renderGrid();
                        Toast.makeText(this, "Раскладка загружена", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(this, "Неверный формат JSON", Toast.LENGTH_LONG).show();
                    }
                }
            } catch (Exception e) {
                Toast.makeText(this, "Ошибка загрузки: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        }
    }

    // ---------- Persistence ----------

    private JSONObject serializeState() throws Exception {
        JSONObject root = new JSONObject();
        root.put("version", DEFAULT_LAYOUT_VERSION);
        root.put("address", String.format(Locale.US, "0x%04X", globalAddress & 0xFFFF));
        root.put("necMode", necMode);
        root.put("repeatDelayMs", repeatDelayMs);
        root.put("repeatMs", repeatMs);
        root.put("repeatAsNec", repeatAsNecFrame);
        root.put("vibStrength", vibStrength);
        root.put("showInfoBar", showInfoBar);
        root.put("btnHeightDp", btnHeightDp);

        JSONArray arr = new JSONArray();
        for (BtnConfig b : buttons) arr.put(b.toJson());
        root.put("buttons", arr);
        return root;
    }

    private boolean deserializeState(String json) {
        try {
            JSONObject root = new JSONObject(json);
            globalAddress = parseHex(root.optString("address", "0xEF11"), DEFAULT_ADDR) & 0xFFFF;
            necMode = Math.max(0, Math.min(3, root.optInt("necMode", DEFAULT_NEC_MODE)));
            repeatDelayMs = Math.max(150, Math.min(1000, root.optInt("repeatDelayMs", 320)));
            repeatMs = Math.max(80, Math.min(1000, root.optInt("repeatMs", 140)));
            repeatAsNecFrame = root.optBoolean("repeatAsNec", false);
            vibStrength = Math.max(0, Math.min(4, root.optInt("vibStrength", 2)));
            showInfoBar = root.optBoolean("showInfoBar", false);
            btnHeightDp = root.optInt("btnHeightDp", 72);

            JSONArray arr = root.getJSONArray("buttons");
            List<BtnConfig> parsed = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                parsed.add(BtnConfig.fromJson(arr.getJSONObject(i)));
            }
            if (!parsed.isEmpty()) {
                buttons.clear();
                buttons.addAll(parsed);
                return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private void saveState() {
        try {
            SharedPreferences sp = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            sp.edit().putString(KEY_STATE, serializeState().toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private void loadState() {
        SharedPreferences sp = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String saved = sp.getString(KEY_STATE, null);
        if (saved == null || !deserializeState(saved)) {
            loadDefaults();
            saveState();
        }
    }

    private void loadDefaults() {
        buttons.clear();

        // Row 1: POWER | (пусто) | MUTE
        buttons.add(new BtnConfig("pwr", "POWER", 0x1D, 4, "#8B2635", false,
                "Питание", "Включение / выключение проектора"));
        buttons.add(BtnConfig.spacer("sp_r1_c", 4));
        buttons.add(new BtnConfig("mut", "MUTE", 0x02, 4, "#6B4C1F", false,
                "Без звука", "Отключить / включить звук"));

        // Row 2: F− | Источник | F+
        buttons.add(new BtnConfig("fmn", "F−", 0x1B, 4, "#462E5C", true,
                "Фокус −", "Сдвиг фокуса − (поддерживает удержание)"));
        buttons.add(new BtnConfig("src", "Источник", 0x1F, 4, "#1F5C45", false,
                "INPUT", "Выбор источника сигнала"));
        buttons.add(new BtnConfig("fpl", "F+", 0x20, 4, "#462E5C", true,
                "Фокус +", "Сдвиг фокуса + (поддерживает удержание)"));

        // Row 3: D-pad top -> (пусто) | ▲ | (пусто)
        buttons.add(BtnConfig.spacer("sp_r3_l", 4));
        buttons.add(new BtnConfig("up", "▲", 0x09, 4, "#28313D", true,
                "", "Стрелка вверх (удержание листает)"));
        buttons.add(BtnConfig.spacer("sp_r3_r", 4));

        // Row 4: D-pad mid -> ◀ | OK | ▶
        buttons.add(new BtnConfig("lft", "◀", 0x0A, 4, "#28313D", true,
                "", "Стрелка влево (удержание листает)"));
        buttons.add(new BtnConfig("ok", "OK", 0x0B, 4, "#1F5C45", false,
                "Выбор", "Подтверждение / ОК"));
        buttons.add(new BtnConfig("rgt", "▶", 0x08, 4, "#28313D", true,
                "", "Стрелка вправо (удержание листает)"));

        // Row 5: D-pad bottom -> (пусто) | ▼ | (пусто)
        buttons.add(BtnConfig.spacer("sp_r5_l", 4));
        buttons.add(new BtnConfig("dwn", "▼", 0x01, 4, "#28313D", true,
                "", "Стрелка вниз (удержание листает)"));
        buttons.add(BtnConfig.spacer("sp_r5_r", 4));

        // Row 6: Назад | MENU | HOME
        buttons.add(new BtnConfig("bck", "Назад", 0x0D, 4, "#28313D", false,
                "BACK", "Назад / выход из пункта"));
        buttons.add(new BtnConfig("mnu", "MENU", 0x1E, 4, "#2B355C", false,
                "Меню", "Меню настроек проектора"));
        buttons.add(new BtnConfig("hom", "HOME", 0x1A, 4, "#1F4A73", false,
                "Домой", "Главный экран"));

        // Row 7: − | (пусто) | +
        buttons.add(new BtnConfig("vdn", "−", 0x15, 4, "#1F4A73", true,
                "Громк. −", "Уменьшить громкость (удержание)"));
        buttons.add(BtnConfig.spacer("sp_r7_c", 4));
        buttons.add(new BtnConfig("vup", "+", 0x11, 4, "#1F4A73", true,
                "Громк. +", "Увеличить громкость (удержание)"));
    }

    // ---------- UI Helpers ----------

    private String getShortSpanLabel(int span) {
        String[] shortLabels = {"1/4", "1/3", "1/2", "2/3", "3/4", "1/1"};
        for (int i = 0; i < WIDTH_SPANS.length; i++) {
            if (WIDTH_SPANS[i] == span) return shortLabels[i];
        }
        return span + "/12";
    }

    private TextView makeChipButton(String text, int bg, int fg) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(fg);
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setPadding(0, dp(7), 0, dp(7));
        tv.setHapticFeedbackEnabled(true);
        tv.setBackground(makeRounded(bg, BORDER_PANEL, 10, 1));
        return tv;
    }

    private TextView makeSmallAction(String text, int bg) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(TEXT_MAIN);
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setPadding(dp(3), dp(8), dp(3), dp(8));
        tv.setHapticFeedbackEnabled(true);
        tv.setBackground(makeRounded(bg, BORDER_PANEL, 8, 1));
        return tv;
    }

    private LinearLayout.LayoutParams weightedMargin(float weight, int rightDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        lp.rightMargin = dp(rightDp);
        return lp;
    }

    private void addLabel(LinearLayout parent, String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTextColor(TEXT_DIM);
        tv.setPadding(0, dp(8), 0, dp(2));
        parent.addView(tv);
    }

    private EditText addField(LinearLayout parent, String label, String value, int inputType) {
        addLabel(parent, label);
        EditText et = new EditText(this);
        et.setText(value);
        et.setInputType(inputType);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        parent.addView(et);
        return et;
    }

    private GradientDrawable makeRounded(int fill, int stroke, int radiusDp, int strokeDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        g.setStroke(dp(strokeDp), stroke);
        return g;
    }

    private GradientDrawable makeSpacerEditBg() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x18FFFFFF);
        g.setCornerRadius(dp(12));
        g.setStroke(dp(1), 0xFF484F58, dp(5), dp(4));
        return g;
    }

    private StateListDrawable makeButtonBg(int baseColor, boolean editHighlight) {
        int border = editHighlight ? 0xFF58A6FF : lighten(baseColor, 0.16f);
        GradientDrawable normal = makeRounded(baseColor, border, 12, 1);
        GradientDrawable pressed = makeRounded(lighten(baseColor, 0.24f), 0xFF79C0FF, 12, 1);
        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_pressed}, pressed);
        sld.addState(new int[]{}, normal);
        return sld;
    }

    private int lighten(int color, float factor) {
        int r = Math.min(255, (int) (Color.red(color) + (255 - Color.red(color)) * factor));
        int g = Math.min(255, (int) (Color.green(color) + (255 - Color.green(color)) * factor));
        int b = Math.min(255, (int) (Color.blue(color) + (255 - Color.blue(color)) * factor));
        return Color.rgb(r, g, b);
    }

    private int safeParseColor(String hex, int fallback) {
        try {
            if (hex == null) return fallback;
            String s = hex.trim();
            if (!s.startsWith("#")) s = "#" + s;
            return Color.parseColor(s);
        } catch (Exception e) {
            return fallback;
        }
    }

    private static int parseHex(String s, int fallback) {
        try {
            if (s == null) return fallback;
            String clean = s.trim().replace("0x", "").replace("0X", "").replace("#", "");
            if (clean.isEmpty()) return fallback;
            return Integer.parseInt(clean, 16);
        } catch (Exception e) {
            return fallback;
        }
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }
}
