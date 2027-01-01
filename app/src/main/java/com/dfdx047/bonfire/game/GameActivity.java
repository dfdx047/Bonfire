// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.game;

import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.system.ErrnoException;
import android.system.Os;
import android.text.InputFilter;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;

import com.dfdx047.bonfire.data.AppLog;
import com.dfdx047.bonfire.data.GameConfig;
import com.dfdx047.bonfire.data.GameOrientation;
import com.dfdx047.bonfire.data.IsoSource;
import com.dfdx047.bonfire.data.LauncherPrefs;
import com.dfdx047.bonfire.data.SoulsGame;
import com.dfdx047.bonfire.drivers.DriverRepository;
import com.dfdx047.bonfire.drivers.TurnipSupport;

import org.libsdl.app.SDLActivity;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Activity do jogo (roda em processo separado ":game").
 * Carrega SDL3 + libgame_ds1.so ou libgame_ds2.so conforme o jogo selecionado na Fogueira.
 */
public class GameActivity extends SDLActivity {
    private static final String TAG = "BonfireGame";
    private SoulsGame mGame = SoulsGame.DS1;
    private GameOverlay mOverlay;
    private AutoPilot mAutoPilot;
    private AdpfController mAdpf;
    private boolean mSelectHeld = false;
    private boolean mStartHeld = false;
    private boolean mComboConsumed = false;
    private Thread mShaderSeed;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        String id = getIntent() != null ? getIntent().getStringExtra(SoulsGame.EXTRA) : null;
        LauncherPrefs prefs = new LauncherPrefs(this);
        mGame = id != null ? SoulsGame.Companion.byId(id) : prefs.getSelectedGame();
        applyOrientation(prefs.getGameOrientation());

        File appDir = getExternalFilesDir(null);
        if (appDir == null) appDir = getFilesDir();
        //noinspection ResultOfMethodCallIgnored
        appDir.mkdirs();

        // Garante que o arquivo .toml existe atualizado antes do runtime ler
        GameConfig.Companion.save(mGame, GameConfig.Companion.load(mGame));

        setEnv("REX_APP_DIR", appDir.getAbsolutePath());
        setEnv("REX_NATIVE_LIB_DIR", getApplicationInfo().nativeLibraryDir);
        setEnv("REX_ASYNC_SHADER_COMPILATION", "true");
        setEnv("SDL_POLL_SENTINEL", "0");
        // Coleta automatica de funcoes indiretas faltantes apenas em builds de depuracao
        if (com.dfdx047.bonfire.BuildConfig.DEBUG) {
            setEnv("DBZ3_COLLECT_UNREGISTERED", "1");
        }

        int isoFd = IsoSource.openFd(this, mGame.getId());
        if (isoFd >= 0) {
            setEnv("SOULS_ISO_FD", Integer.toString(isoFd));
            Log.i(TAG, "Montando ISO direta (fd=" + isoFd + ") para " + mGame.getId());
        }

        if (mGame == SoulsGame.DS1) {
            File builtinPtbr = com.dfdx047.bonfire.data.BuiltinPtbr.ensureExtracted(this, mGame);
            if (builtinPtbr != null) {
                setEnv("SOULS_BUILTIN_PTBR_DIR", builtinPtbr.getAbsolutePath());
            }
        }

        installCustomVulkanDriver(appDir);
        applyTurnipAutoEnv(appDir);
        final boolean safeAfterGpuLoss = applySafeModeAfterGpuLoss(appDir);
        applyCvarOverrides(new File(appDir, "cvars.txt"));
        prepareLogFile(appDir);
        mShaderSeed = new Thread(() -> com.dfdx047.bonfire.data.ShaderSeed.prepare(getApplicationContext(), mGame), "shader-seed");
        mShaderSeed.start();

        AppLog.INSTANCE.i("game", "Iniciando " + mGame.getDisplayName() + " (" + mGame.getLibName() + ".so)");
        super.onCreate(savedInstanceState);
        enterImmersive();
        if (safeAfterGpuLoss) {
            android.widget.Toast.makeText(this, com.dfdx047.bonfire.R.string.gpu_lost_safe_session, android.widget.Toast.LENGTH_LONG).show();
        }
        NativeGameState.INSTANCE.setVolume(GameConfig.Companion.load(mGame).getVolume());
        reportDisplayRefreshRate();

        if (mSurface != null) {
            mSurface.setLayoutParams(new RelativeLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
            ));
        }
        if (mLayout != null) {
            mOverlay = new GameOverlay(this, mGame);
            mOverlay.attachTo(mLayout);
        }
        if (com.dfdx047.bonfire.BuildConfig.DEBUG) {
            mAutoPilot = new AutoPilot(this, mOverlay);
            mAutoPilot.register();
        }
        GameConfig loadedCfg = GameConfig.Companion.load(mGame);
        applyPreferredRefreshRate(loadedCfg);
        int targetFps = (mGame == SoulsGame.DS1) ? 30 : (loadedCfg.getFrameRate() > 0 ? loadedCfg.getFrameRate() : 60);
        mAdpf = new AdpfController(
                this,
                mGame,
                targetFps,
                () -> NativeGameState.INSTANCE.frames(),
                () -> 0
        );
        mAdpf.start();
    }

    @Override
    protected String[] getLibraries() {
        return new String[] {"SDL3", "rexruntime", "rexgpu-xenos", "game_" + mGame.getId()};
    }

    @Override
    protected String getMainSharedObject() {
        return getApplicationInfo().nativeLibraryDir + "/libgame_" + mGame.getId() + ".so";
    }

    @Override
    protected String[] getArguments() {
        // Thread do SDL, antes de o jogo comecar: a lista de shaders tem de estar pronta quando o renderizador abrir o cache.
        try {
            if (mShaderSeed != null) mShaderSeed.join(5000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        File appDir = getExternalFilesDir(null);
        if (appDir == null) appDir = getFilesDir();
        File toml = new File(appDir, mGame.getTomlName());
        return new String[] {"--config=" + toml.getAbsolutePath()};
    }

    @Override
    public void setOrientationBis(int w, int h, boolean resizable, String hint) {
        runOnUiThread(() -> applyOrientation(new LauncherPrefs(this).getGameOrientation()));
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        enterImmersive();
        if (mSurface != null) {
            mSurface.setLayoutParams(new RelativeLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
            ));
            mSurface.requestLayout();
        }
    }

    private void applyOrientation(GameOrientation mode) {
        if (isInMultiWindowMode()) {
            return;
        }
        int ori;
        if (mode == GameOrientation.PORTRAIT) {
            ori = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
        } else if (mode == GameOrientation.AUTO) {
            ori = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
        } else {
            ori = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
        }
        if (getRequestedOrientation() != ori) {
            setRequestedOrientation(ori);
        }
    }

    @SuppressWarnings("deprecation")
    private void enterImmersive() {
        Window window = getWindow();
        window.clearFlags(WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN);
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        WindowManager.LayoutParams params = window.getAttributes();
        params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        window.setAttributes(params);
        window.setDecorFitsSystemWindows(false);
        WindowInsetsController ctrl = window.getInsetsController();
        if (ctrl != null) {
            ctrl.hide(WindowInsets.Type.systemBars());
            ctrl.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) enterImmersive();
    }

    @Override
    protected void onPause() {
        if (mAdpf != null) mAdpf.onPause();
        if (mOverlay != null) mOverlay.onPause();
        NativeGameState.INSTANCE.setPaused(true);
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mAdpf != null) mAdpf.onResume();
        if (mOverlay != null) mOverlay.onResume();
        reportDisplayRefreshRate();
        // Also retry after SDLMain loads libgame_ds*.so so native never stays at 0 Hz!
        getWindow().getDecorView().postDelayed(this::reportDisplayRefreshRate, 1500);
        getWindow().getDecorView().postDelayed(this::reportDisplayRefreshRate, 4000);
        NativeGameState.INSTANCE.setPaused(false);
    }

    public void onLiveConfigRefreshRateChanged(GameConfig cfg) {
        runOnUiThread(() -> {
            applyPreferredRefreshRate(cfg);
            if (mAdpf != null) {
                int fps = (mGame == SoulsGame.DS1) ? 30 : (cfg.getFrameRate() > 0 ? cfg.getFrameRate() : 60);
                mAdpf.updateTargetFps(fps);
            }
        });
    }

    private void applyPreferredRefreshRate(GameConfig cfg) {
        try {
            if (cfg.getFrameGen() == com.dfdx047.bonfire.data.FrameGenMode.OFF) return;
            android.view.Display display = getDisplay();
            if (display == null) return;
            int baseFps = (mGame == SoulsGame.DS2 && cfg.getFrameRate() == 60) ? 60 : 30;
            android.view.Display.Mode cur = display.getMode();
            // 4x precisa de base x 4 (30->120); sem um modo assim, o presenter volta a 2x e a tela tambem.
            int wantHz = baseFps * 2;
            if (cfg.getFrameGenMultiplier() >= 3) {
                for (android.view.Display.Mode m : display.getSupportedModes()) {
                    if (m.getPhysicalWidth() == cur.getPhysicalWidth() &&
                        m.getPhysicalHeight() == cur.getPhysicalHeight() &&
                        m.getRefreshRate() + 1.0f >= baseFps * 4) {
                        wantHz = baseFps * 4;
                        break;
                    }
                }
            }
            android.view.Display.Mode best = null;
            float bestDiff = Float.MAX_VALUE;
            for (android.view.Display.Mode m : display.getSupportedModes()) {
                if (m.getPhysicalWidth() != cur.getPhysicalWidth() ||
                    m.getPhysicalHeight() != cur.getPhysicalHeight()) continue;
                float hz = m.getRefreshRate();
                if (hz + 1.0f < wantHz) continue;
                // Prefer exact target (60 Hz for 30->60, 120 Hz for 60->120) so FIFO aligns 1:1.
                float diff = Math.abs(hz - wantHz);
                if (diff < bestDiff) {
                    bestDiff = diff;
                    best = m;
                }
            }
            if (best != null) {
                if (best.getModeId() != cur.getModeId()) {
                    WindowManager.LayoutParams lp = getWindow().getAttributes();
                    lp.preferredDisplayModeId = best.getModeId();
                    getWindow().setAttributes(lp);
                    Log.i(TAG, "ZeroFG: locked display mode to " + best.getRefreshRate() + " Hz (want " + wantHz + " Hz)");
                }
                NativeGameState.INSTANCE.setDisplayRefreshRate(best.getRefreshRate());
            }
        } catch (Throwable ignored) {
        }
    }

    private void reportDisplayRefreshRate() {
        try {
            android.view.Display display = getDisplay();
            if (display != null) {
                float hz = display.getRefreshRate();
                if (hz > 1.0f && hz < 1000.0f) {
                    NativeGameState.INSTANCE.setDisplayRefreshRate(hz);
                    Log.i(TAG, "Display refresh rate: " + hz + " Hz");
                }
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        if (mAdpf != null) mAdpf.stop();
        if (mOverlay != null) mOverlay.onDestroy();
        if (mAutoPilot != null) mAutoPilot.unregister();
        super.onDestroy();
        // Processo :game dedicado nao pode ser reutilizado entre sessoes/trocas de driver
        // (SDL3, ReXGlue e libadrenotools mantem estado global nativo por processo).
        android.os.Process.killProcess(android.os.Process.myPid());
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (mOverlay != null) mOverlay.onScreenTouch(ev);
        return super.dispatchTouchEvent(ev);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        if (mOverlay != null) {
            if (mOverlay.isMenuOpen() && mOverlay.handleGamepadMotion(ev)) {
                return true;
            }
            mOverlay.onPhysicalInput(ev.getDevice());
        }
        return super.dispatchGenericMotionEvent(ev);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (mOverlay != null) {
            int code = event.getKeyCode();
            int action = event.getAction();
            // Atalho de controle: SELECT + START abre/fecha o menu lateral
            if (code == KeyEvent.KEYCODE_BUTTON_SELECT) {
                mSelectHeld = (action == KeyEvent.ACTION_DOWN);
                if (!mSelectHeld) mComboConsumed = false;
            } else if (code == KeyEvent.KEYCODE_BUTTON_START) {
                mStartHeld = (action == KeyEvent.ACTION_DOWN);
                if (!mStartHeld) mComboConsumed = false;
            }
            if (mSelectHeld && mStartHeld && !mComboConsumed) {
                mComboConsumed = true;
                mOverlay.toggleMenu(true);
                return true;
            }

            if (code == KeyEvent.KEYCODE_BACK) {
                if (action == KeyEvent.ACTION_UP) {
                    if (mOverlay.onBackPressed()) return true;
                }
                return true;
            }

            if (mOverlay.isMenuOpen()) {
                if (mOverlay.handleGamepadKey(event)) return true;
                int sources = event.getSource();
                boolean isPad = (sources & android.view.InputDevice.SOURCE_GAMEPAD) == android.view.InputDevice.SOURCE_GAMEPAD ||
                        (sources & android.view.InputDevice.SOURCE_JOYSTICK) == android.view.InputDevice.SOURCE_JOYSTICK ||
                        (sources & android.view.InputDevice.SOURCE_DPAD) == android.view.InputDevice.SOURCE_DPAD;
                if (isPad) return true;
            }

            mOverlay.onPhysicalInput(event.getDevice());
        }
        return super.dispatchKeyEvent(event);
    }

    private void applyTurnipAutoEnv(File appDir) {
        if (Os.getenv("REX_VULKAN_DRIVER_NAME") == null) return;
        File activeDir = new File(appDir, "driver");
        File[] sos = activeDir.listFiles((d, n) -> !n.startsWith(".") && n.endsWith(".so"));
        if (sos == null || sos.length == 0) return;
        final com.dfdx047.bonfire.drivers.DriverKind kind = DriverRepository.INSTANCE.activeDriverKind();
        if (kind == com.dfdx047.bonfire.drivers.DriverKind.PANVK && Os.getenv("PANVK_DEBUG") == null) {
            for (Map.Entry<String, String> e : DriverRepository.INSTANCE.panvkEnv(DriverRepository.INSTANCE.gpuName(true)).entrySet()) {
                setEnv(e.getKey(), e.getValue());
                AppLog.INSTANCE.i("driver", "PanVK: " + e.getKey() + "=" + e.getValue());
            }
        }
        if (kind != com.dfdx047.bonfire.drivers.DriverKind.TURNIP) {
            return;
        }
        TurnipSupport.Gpu gpu = TurnipSupport.detect();
        HashMap<String, String> env = new HashMap<>();
        TurnipSupport.applyAutoEnv(gpu, env);
        for (Map.Entry<String, String> e : env.entrySet()) {
            setEnv(e.getKey(), e.getValue());
            Log.i(TAG, "Turnip auto: " + e.getKey() + "=" + e.getValue());
        }
    }

    private void installCustomVulkanDriver(File appDir) {
        unsetEnv("REX_VULKAN_DRIVER_DIR");
        unsetEnv("REX_VULKAN_DRIVER_NAME");
        unsetEnv("TU_DEBUG");
        unsetEnv("FD_DEV_FEATURES");

        File internalDir = new File(getFilesDir(), "driver");
        File activeDir = new File(appDir, "driver");
        File failMarker = new File(activeDir, ".failed");
        if (failMarker.isFile()) {
            //noinspection ResultOfMethodCallIgnored
            failMarker.delete();
        }
        com.dfdx047.bonfire.drivers.InstalledDriver active = DriverRepository.INSTANCE.activeDriverInfo();
        File[] candidates = activeDir.listFiles((dir, name) -> !name.startsWith(".") && name.endsWith(".so"));
        if (candidates == null || candidates.length == 0 || active == null) {
            deleteRecursively(internalDir);
            return;
        }
        String incompat = DriverRepository.INSTANCE.validateCompatibility(active);
        if (incompat != null) {
            Log.e(TAG, "Driver alternativo incompativel: " + incompat + " -> usando driver do sistema");
            try {
                Files.write(failMarker.toPath(), incompat.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (IOException ignored) {
            }
            deleteRecursively(internalDir);
            return;
        }
        File mainLib = active.getLibrary();
        try {
            deleteRecursively(internalDir);
            //noinspection ResultOfMethodCallIgnored
            internalDir.mkdirs();
            for (File so : candidates) {
                File dst = new File(internalDir, so.getName());
                Files.copy(so.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING);
                //noinspection ResultOfMethodCallIgnored
                dst.setReadable(true, false);
                //noinspection ResultOfMethodCallIgnored
                dst.setExecutable(true, false);
            }
            setEnv("REX_VULKAN_DRIVER_DIR", internalDir.getAbsolutePath() + "/");
            setEnv("REX_VULKAN_DRIVER_NAME", mainLib.getName());
            Log.i(TAG, "Driver Vulkan alternativo: " + mainLib.getName() + " (" + active.getKind() + ")");
        } catch (IOException e) {
            Log.e(TAG, "Erro ao preparar driver alternativo", e);
            deleteRecursively(internalDir);
        }
    }

    private void prepareLogFile(File appDir) {
        File logs = new File(appDir, "logs");
        //noinspection ResultOfMethodCallIgnored
        logs.mkdirs();
        File log = new File(logs, mGame.getId() + "_last.log");
        //noinspection ResultOfMethodCallIgnored
        log.delete();
        if (Os.getenv("REX_LOG_FILE") == null) {
            setEnv("REX_LOG_FILE", log.getAbsolutePath());
        }
    }

    private static void applyCvarOverrides(File file) {
        if (!file.isFile()) return;
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                String name = line.substring(0, eq).trim();
                String value = line.substring(eq + 1).trim();
                if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                    value = value.substring(1, value.length() - 1);
                }
                if (name.startsWith("env:")) {
                    setEnv(name.substring(4).trim(), value);
                } else {
                    setEnv("REX_" + name.toUpperCase(Locale.ROOT), value);
                }
            }
        } catch (IOException e) {
            Log.e(TAG, "Falha a ler cvars.txt", e);
        }
    }

    /**
     * A GPU parou de responder na sessao anterior: esta abre com o perfil do modo seguro, sem mudar a escolha do
     * usuario no arquivo. O motivo fica em logs/, e a sessao seguinte volta ao normal. Se a GPU parar tambem no modo
     * seguro, o motivo vai direto para logs/: o modo seguro nao se repete em ciclo num aparelho em que ele piora.
     */
    private boolean applySafeModeAfterGpuLoss(File appDir) {
        File marker = new File(appDir, "gpu_lost_" + mGame.getId() + ".txt");
        setEnv("SOULS_GPU_LOST_FILE", marker.getAbsolutePath());
        if (!marker.isFile()) return false;
        File last = new File(new File(appDir, "logs"), marker.getName());
        //noinspection ResultOfMethodCallIgnored
        last.getParentFile().mkdirs();
        if (!marker.renameTo(last)) {
            //noinspection ResultOfMethodCallIgnored
            marker.delete();
        }
        setEnv("SOULS_GPU_LOST_FILE", new File(last.getParentFile(), "gpu_lost_" + mGame.getId() + "_seguro.txt").getAbsolutePath());
        for (java.util.Map.Entry<String, String> e : GameConfig.Companion.safeModeOverrides(mGame).entrySet()) {
            setEnv("REX_" + e.getKey().toUpperCase(Locale.ROOT), e.getValue());
        }
        AppLog.INSTANCE.w("game", "A GPU parou na sessao anterior; esta usa o modo seguro. Motivo em logs/" + marker.getName(), null);
        return true;
    }

    private static void deleteRecursively(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File c : children) deleteRecursively(c);
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    private static void setEnv(String name, String value) {
        try {
            Os.setenv(name, value, true);
        } catch (ErrnoException e) {
            Log.e(TAG, "Falha setenv " + name, e);
        }
    }

    private static void unsetEnv(String name) {
        try {
            Os.unsetenv(name);
        } catch (ErrnoException ignored) {
        }
    }

    /**
     * Chamado via JNI por XamShowKeyboardUI (criacao de personagem / nome do save).
     * Mostra um painel escuro dentro da propria janela do jogo (mLayout) para nunca tirar o foco
     * do SDL/Vulkan nem pausar a superficie de renderizacao.
     */
    public String showKeyboardDialog(String title, String description, String defaultText, int maxLength) {
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<String> result = new AtomicReference<>(null);
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || mLayout == null) {
                latch.countDown();
                return;
            }
            final float d = getResources().getDisplayMetrics().density;
            final FrameLayout backdrop = new FrameLayout(this);
            backdrop.setBackgroundColor(Color.argb(175, 4, 3, 2));
            backdrop.setClickable(true);
            backdrop.setFocusable(true);

            final LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            int pad = (int) (18 * d);
            card.setPadding(pad, (int) (14 * d), pad, (int) (14 * d));
            GradientDrawable cardBg = new GradientDrawable();
            cardBg.setColor(Color.rgb(18, 14, 12));
            cardBg.setCornerRadius(10 * d);
            cardBg.setStroke((int) (1.5f * d), Color.rgb(162, 120, 74));
            card.setBackground(cardBg);

            String headerText = (description != null && !description.isEmpty())
                    ? description
                    : ((title != null && !title.isEmpty()) ? title : mGame.getDisplayName());
            TextView header = new TextView(this);
            header.setText(headerText);
            header.setTextColor(Color.rgb(236, 220, 192));
            header.setTextSize(15f);
            header.setTypeface(Typeface.SERIF, Typeface.BOLD);
            header.setPadding(0, 0, 0, (int) (10 * d));
            card.addView(header);

            final EditText input = new EditText(this);
            input.setSingleLine(true);
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            input.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
            input.setTextColor(Color.rgb(244, 232, 208));
            input.setHintTextColor(Color.rgb(138, 124, 106));
            GradientDrawable inputBg = new GradientDrawable();
            inputBg.setColor(Color.rgb(10, 8, 7));
            inputBg.setCornerRadius(6 * d);
            inputBg.setStroke((int) (1 * d), Color.rgb(112, 86, 58));
            input.setBackground(inputBg);
            input.setPadding((int) (12 * d), (int) (9 * d), (int) (12 * d), (int) (9 * d));
            if (maxLength > 0) {
                input.setFilters(new InputFilter[] { new InputFilter.LengthFilter(maxLength) });
            }
            String initial = (defaultText != null && !defaultText.isEmpty()) ? defaultText : "";
            input.setText(initial);
            input.setSelection(initial.length());
            input.setHint(getString(com.dfdx047.bonfire.R.string.kb_name_hint));
            card.addView(input);

            final Runnable[] closeRef = new Runnable[1];
            final java.util.concurrent.atomic.AtomicBoolean done = new java.util.concurrent.atomic.AtomicBoolean(false);
            closeRef[0] = () -> {
                InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
                }
                mLayout.removeView(backdrop);
                enterImmersive();
                latch.countDown();
            };

            LinearLayout actions = new LinearLayout(this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setGravity(Gravity.END);
            actions.setPadding(0, (int) (12 * d), 0, 0);

            Button cancelBtn = new Button(this);
            cancelBtn.setText(getString(com.dfdx047.bonfire.R.string.cancel));
            cancelBtn.setTextColor(Color.rgb(196, 178, 152));
            cancelBtn.setBackgroundColor(Color.TRANSPARENT);
            cancelBtn.setOnClickListener(v -> {
                if (done.compareAndSet(false, true)) {
                    result.set(null);
                    closeRef[0].run();
                }
            });

            Button okBtn = new Button(this);
            okBtn.setText(getString(com.dfdx047.bonfire.R.string.kb_confirm));
            okBtn.setTextColor(Color.rgb(255, 232, 190));
            GradientDrawable okBg = new GradientDrawable();
            okBg.setColor(Color.rgb(142, 62, 22));
            okBg.setCornerRadius(6 * d);
            okBtn.setBackground(okBg);
            okBtn.setPadding((int) (16 * d), (int) (6 * d), (int) (16 * d), (int) (6 * d));
            okBtn.setOnClickListener(v -> {
                if (done.compareAndSet(false, true)) {
                    result.set(input.getText().toString());
                    closeRef[0].run();
                }
            });

            actions.addView(cancelBtn);
            actions.addView(okBtn);
            card.addView(actions);

            FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                    (int) (360 * d),
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.CENTER_HORIZONTAL
            );
            cardLp.topMargin = (int) (26 * d);
            backdrop.addView(card, cardLp);

            input.setOnEditorActionListener((v, actionId, event) -> {
                if (actionId == EditorInfo.IME_ACTION_DONE ||
                        (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_UP)) {
                    if (done.compareAndSet(false, true)) {
                        result.set(input.getText().toString());
                        closeRef[0].run();
                    }
                    return true;
                }
                return false;
            });

            mLayout.addView(backdrop, new RelativeLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
            ));
            backdrop.bringToFront();
            input.setFocusableInTouchMode(true);
            input.requestFocus();
            input.postDelayed(() -> {
                InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
                }
            }, 80L);
        });
        try {
            latch.await();
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        return result.get();
    }
}
