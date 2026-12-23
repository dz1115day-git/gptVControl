package com.vcontrol.remote;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHidDevice;
import android.bluetooth.BluetoothHidDeviceAppSdpSettings;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * VControl: turns the Android phone into a Bluetooth HID Consumer Control device.
 * Keep this screen in the foreground while using the phone's physical volume keys.
 */
public class MainActivity extends Activity {
    private static final int REQUEST_PERMISSIONS = 501;
    private static final int REQUEST_ENABLE_BLUETOOTH = 502;
    private static final int REQUEST_DISCOVERABLE = 503;
    private static final int REPORT_ID = 1;
    private static final int KEY_VOLUME_UP_MASK = 0x01;
    private static final int KEY_VOLUME_DOWN_MASK = 0x02;
    private static final String PREFS = "vcontrol_settings";
    private static final String PREF_STEP = "step_count";
    private static final String PREF_OLD_BT_NAME = "old_bluetooth_name";
    private static final String PREF_TEMP_NAME_ACTIVE = "temporary_name_active";

    // HID Consumer Control: Volume Increment / Volume Decrement, 1-bit each.
    private static final byte[] REPORT_DESCRIPTOR = new byte[] {
            0x05, 0x0C,       // Usage Page (Consumer)
            0x09, 0x01,       // Usage (Consumer Control)
            (byte) 0xA1, 0x01,// Collection (Application)
            (byte) 0x85, 0x01,//   Report ID (1)
            0x15, 0x00,       //   Logical Minimum (0)
            0x25, 0x01,       //   Logical Maximum (1)
            0x09, (byte) 0xE9,//   Usage (Volume Increment)
            0x09, (byte) 0xEA,//   Usage (Volume Decrement)
            0x75, 0x01,       //   Report Size (1)
            (byte) 0x95, 0x02,//   Report Count (2)
            (byte) 0x81, 0x02,//   Input (Data, Variable, Absolute)
            0x75, 0x06,       //   Report Size (6)
            (byte) 0x95, 0x01,//   Report Count (1)
            (byte) 0x81, 0x03,//   Input (Constant, Variable, Absolute) - padding
            (byte) 0xC0       // End Collection
    };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private BluetoothAdapter bluetoothAdapter;
    private BluetoothHidDevice hidDevice;
    private boolean profileRequesting = false;
    private boolean appRegistered = false;
    private boolean pairingRequested = false;
    private BluetoothDevice connectedDevice;
    private int stepCount = 1;

    private TextView statusTitle;
    private TextView statusDetail;
    private TextView deviceLine;
    private TextView stepSummary;
    private TextView lastAction;
    private Button pairButton;
    private Button chooseDeviceButton;
    private RadioGroup stepGroup;
    private boolean receiverRegistered = false;

    private final BluetoothProfile.ServiceListener profileListener = new BluetoothProfile.ServiceListener() {
        @Override
        public void onServiceConnected(int profile, BluetoothProfile proxy) {
            if (profile != BluetoothProfile.HID_DEVICE) return;
            hidDevice = (BluetoothHidDevice) proxy;
            profileRequesting = false;
            setStatus("蓝牙遥控模块已就绪", "正在注册 VControl 多媒体设备…");
            registerHidApp();
        }

        @Override
        public void onServiceDisconnected(int profile) {
            if (profile == BluetoothProfile.HID_DEVICE) {
                hidDevice = null;
                appRegistered = false;
                connectedDevice = null;
                profileRequesting = false;
                refreshStatus();
            }
        }
    };

    private final BluetoothHidDevice.Callback hidCallback = new BluetoothHidDevice.Callback() {
        @Override
        public void onAppStatusChanged(BluetoothDevice pluggedDevice, boolean registered) {
            appRegistered = registered;
            if (registered) {
                setStatus("VControl 已就绪", "请在电脑的蓝牙设备列表中搜索并配对 VControl。");
                if (pairingRequested) requestDiscoverable();
            } else {
                connectedDevice = null;
                setStatus("蓝牙遥控未注册", "请重新点击“开始配对”。");
            }
            refreshConnectionLine();
        }

        @Override
        public void onConnectionStateChanged(BluetoothDevice device, int state) {
            if (state == BluetoothProfile.STATE_CONNECTED) {
                connectedDevice = device;
                setStatus("已连接电脑", "现在可以用手机音量键控制电脑音量。");
            } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                if (connectedDevice != null && connectedDevice.equals(device)) connectedDevice = null;
                setStatus(appRegistered ? "等待电脑连接" : "蓝牙遥控未注册",
                        appRegistered ? "打开电脑蓝牙，连接已配对的 VControl。" : "请重新启动蓝牙遥控。");
            } else if (state == BluetoothProfile.STATE_CONNECTING) {
                setStatus("正在连接电脑…", safeName(device));
            } else if (state == BluetoothProfile.STATE_DISCONNECTING) {
                setStatus("正在断开连接…", safeName(device));
            }
            refreshConnectionLine();
        }

        @Override
        public void onGetReport(BluetoothDevice device, byte type, byte id, int bufferSize) {
            if (hidDevice != null && type == BluetoothHidDevice.REPORT_TYPE_INPUT && id == REPORT_ID) {
                try {
                    hidDevice.replyReport(device, type, id, new byte[]{0x00});
                } catch (SecurityException ignored) {
                    // Permission can be revoked while the device is paired.
                }
            }
        }
    };

    private final BroadcastReceiver bluetoothReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(intent.getAction())) {
                int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
                if (state == BluetoothAdapter.STATE_OFF) {
                    appRegistered = false;
                    connectedDevice = null;
                    setStatus("手机蓝牙已关闭", "开启蓝牙后重新点击“开始配对”。");
                } else if (state == BluetoothAdapter.STATE_ON) {
                    refreshStatus();
                }
            } else if (BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(intent.getAction())) {
                refreshConnectionLine();
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        stepCount = getSharedPreferences(PREFS, MODE_PRIVATE).getInt(PREF_STEP, 1);
        bluetoothAdapter = BluetoothAdapter.getDefaultAdapter();
        buildUi();
        registerBluetoothReceiver();
        refreshStatus();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(0xFFF4F7FB);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(20), dp(22), dp(20), dp(24));
        scroll.addView(page);

        TextView brand = text("VControl", 30, 0xFF14213D, true);
        page.addView(brand);
        TextView subtitle = text("蓝牙电脑音量遥控器", 14, 0xFF68758A, false);
        LinearLayout.LayoutParams subtitleLp = params(-1, -2);
        subtitleLp.topMargin = dp(3);
        page.addView(subtitle, subtitleLp);

        LinearLayout statusCard = card();
        LinearLayout.LayoutParams cardLp = params(-1, -2);
        cardLp.topMargin = dp(22);
        page.addView(statusCard, cardLp);
        TextView section = text("连接状态", 13, 0xFF778399, true);
        statusCard.addView(section);
        statusTitle = text("正在检查蓝牙…", 18, 0xFF17243A, true);
        LinearLayout.LayoutParams statusTitleLp = params(-1, -2);
        statusTitleLp.topMargin = dp(9);
        statusCard.addView(statusTitle, statusTitleLp);
        statusDetail = text("请稍候", 13, 0xFF6A778D, false);
        LinearLayout.LayoutParams detailLp = params(-1, -2);
        detailLp.topMargin = dp(5);
        statusCard.addView(statusDetail, detailLp);
        deviceLine = text("目标电脑：未连接", 12, 0xFF8A95A7, false);
        LinearLayout.LayoutParams deviceLp = params(-1, -2);
        deviceLp.topMargin = dp(12);
        statusCard.addView(deviceLine, deviceLp);

        TextView remoteTitle = text("电脑音量控制", 18, 0xFF17243A, true);
        LinearLayout.LayoutParams remoteTitleLp = params(-1, -2);
        remoteTitleLp.topMargin = dp(24);
        page.addView(remoteTitle, remoteTitleLp);
        TextView remoteHint = text("也可以直接按手机机身侧面的音量键", 12, 0xFF778399, false);
        LinearLayout.LayoutParams remoteHintLp = params(-1, -2);
        remoteHintLp.topMargin = dp(4);
        page.addView(remoteHint, remoteHintLp);

        LinearLayout remoteRow = new LinearLayout(this);
        remoteRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams remoteRowLp = params(-1, dp(104));
        remoteRowLp.topMargin = dp(14);
        page.addView(remoteRow, remoteRowLp);

        Button minus = bigButton("−", "音量减", 0xFFFFFFFF, 0xFF1D2A42);
        Button plus = bigButton("＋", "音量加", 0xFF2563EB, 0xFFFFFFFF);
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, -1, 1f);
        remoteRow.addView(minus, half);
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(0, -1, 1f);
        half2.leftMargin = dp(12);
        remoteRow.addView(plus, half2);
        minus.setOnClickListener(v -> sendVolume(false));
        plus.setOnClickListener(v -> sendVolume(true));

        LinearLayout stepCard = card();
        LinearLayout.LayoutParams stepCardLp = params(-1, -2);
        stepCardLp.topMargin = dp(20);
        page.addView(stepCard, stepCardLp);
        TextView stepTitle = text("每次按键的调节量", 16, 0xFF17243A, true);
        stepCard.addView(stepTitle);
        TextView stepHint = text("每按一次音量键，向电脑发送几次音量指令", 12, 0xFF778399, false);
        LinearLayout.LayoutParams stepHintLp = params(-1, -2);
        stepHintLp.topMargin = dp(4);
        stepCard.addView(stepHint, stepHintLp);

        stepGroup = new RadioGroup(this);
        stepGroup.setOrientation(RadioGroup.HORIZONTAL);
        LinearLayout.LayoutParams groupLp = params(-1, -2);
        groupLp.topMargin = dp(12);
        stepCard.addView(stepGroup, groupLp);
        int[] options = new int[]{1, 2, 3, 5, 10};
        for (int value : options) {
            RadioButton rb = new RadioButton(this);
            rb.setId(100 + value);
            rb.setText(value + "x");
            rb.setTextSize(13);
            rb.setTextColor(0xFF23324B);
            rb.setButtonTintList(android.content.res.ColorStateList.valueOf(0xFF2563EB));
            rb.setPadding(dp(2), 0, dp(2), 0);
            stepGroup.addView(rb, new RadioGroup.LayoutParams(0, dp(42), 1f));
        }
        stepGroup.check(100 + stepCount);
        stepGroup.setOnCheckedChangeListener((group, checkedId) -> {
            int selected = checkedId - 100;
            if (selected == 1 || selected == 2 || selected == 3 || selected == 5 || selected == 10) {
                stepCount = selected;
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(PREF_STEP, stepCount).apply();
                if (stepSummary != null) stepSummary.setText("当前：每次按键 " + stepCount + " 格");
            }
        });
        stepSummary = text("当前：每次按键 " + stepCount + " 格", 12, 0xFF2563EB, true);
        LinearLayout.LayoutParams summaryLp = params(-1, -2);
        summaryLp.topMargin = dp(4);
        stepCard.addView(stepSummary, summaryLp);

        LinearLayout actionCard = card();
        LinearLayout.LayoutParams actionCardLp = params(-1, -2);
        actionCardLp.topMargin = dp(20);
        page.addView(actionCard, actionCardLp);
        TextView connectTitle = text("电脑连接", 16, 0xFF17243A, true);
        actionCard.addView(connectTitle);
        pairButton = actionButton("开始配对", true);
        LinearLayout.LayoutParams pairLp = params(-1, dp(48));
        pairLp.topMargin = dp(13);
        actionCard.addView(pairButton, pairLp);
        pairButton.setOnClickListener(v -> beginPairing());

        chooseDeviceButton = actionButton("连接已配对电脑", false);
        LinearLayout.LayoutParams chooseLp = params(-1, dp(46));
        chooseLp.topMargin = dp(9);
        actionCard.addView(chooseDeviceButton, chooseLp);
        chooseDeviceButton.setOnClickListener(v -> showBondedDevices());

        Button settings = actionButton("打开手机蓝牙设置", false);
        LinearLayout.LayoutParams settingsLp = params(-1, dp(46));
        settingsLp.topMargin = dp(9);
        actionCard.addView(settings, settingsLp);
        settings.setOnClickListener(v -> {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS));
            } catch (Exception e) {
                toast("无法打开蓝牙设置");
            }
        });

        lastAction = text("提示：首次使用，请先让电脑与 VControl 配对。", 12, 0xFF78859A, false);
        LinearLayout.LayoutParams footerLp = params(-1, -2);
        footerLp.topMargin = dp(18);
        page.addView(lastAction, footerLp);

        TextView version = text("VControl  1.0.0", 11, 0xFFA2AABA, false);
        version.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams versionLp = params(-1, -2);
        versionLp.topMargin = dp(18);
        page.addView(version, versionLp);

        setContentView(scroll);
    }

    private void beginPairing() {
        pairingRequested = true;
        if (bluetoothAdapter == null) {
            setStatus("设备不支持蓝牙", "VControl 需要支持蓝牙的 Android 手机。");
            return;
        }
        if (!hasBluetoothPermissions()) {
            requestBluetoothPermissions();
            return;
        }
        try {
            if (!bluetoothAdapter.isEnabled()) {
                startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQUEST_ENABLE_BLUETOOTH);
                return;
            }
            setTemporaryBluetoothName();
            ensureHidProfile();
        } catch (SecurityException e) {
            requestBluetoothPermissions();
        }
    }

    private void setTemporaryBluetoothName() {
        if (bluetoothAdapter == null || !hasBluetoothPermissions()) return;
        android.content.SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        try {
            // Recover the original name if a previous app process was killed unexpectedly.
            if (prefs.getBoolean(PREF_TEMP_NAME_ACTIVE, false)) {
                String previous = prefs.getString(PREF_OLD_BT_NAME, null);
                if (previous != null && !previous.trim().isEmpty()) bluetoothAdapter.setName(previous);
                prefs.edit().putBoolean(PREF_TEMP_NAME_ACTIVE, false).apply();
            }
            String original = bluetoothAdapter.getName();
            prefs.edit().putString(PREF_OLD_BT_NAME, original).putBoolean(PREF_TEMP_NAME_ACTIVE, true).apply();
            if (!bluetoothAdapter.setName("VControl")) {
                prefs.edit().putBoolean(PREF_TEMP_NAME_ACTIVE, false).apply();
            }
        } catch (SecurityException ignored) {
            // The HID service can still use the SDP name even if the local name cannot be changed.
        }
    }

    private void restoreBluetoothName() {
        if (bluetoothAdapter == null || !hasBluetoothPermissions()) return;
        android.content.SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!prefs.getBoolean(PREF_TEMP_NAME_ACTIVE, false)) return;
        try {
            String original = prefs.getString(PREF_OLD_BT_NAME, null);
            if (original != null && !original.trim().isEmpty()) bluetoothAdapter.setName(original);
            prefs.edit().putBoolean(PREF_TEMP_NAME_ACTIVE, false).apply();
        } catch (SecurityException ignored) { }
    }

    private void ensureHidProfile() {
        if (hidDevice != null) {
            if (!appRegistered) registerHidApp();
            else requestDiscoverable();
            return;
        }
        if (profileRequesting) {
            setStatus("正在初始化蓝牙…", "请稍候，不需要重复点击。");
            return;
        }
        profileRequesting = true;
        setStatus("正在初始化蓝牙…", "正在启动 VControl 多媒体设备服务。");
        try {
            boolean accepted = bluetoothAdapter.getProfileProxy(this, profileListener, BluetoothProfile.HID_DEVICE);
            if (!accepted) {
                profileRequesting = false;
                setStatus("手机暂不支持 HID Device", "该手机的蓝牙固件可能未开放蓝牙键盘/遥控器设备模式。");
            }
        } catch (SecurityException e) {
            profileRequesting = false;
            requestBluetoothPermissions();
        } catch (Exception e) {
            profileRequesting = false;
            setStatus("无法启动蓝牙遥控", "请检查系统蓝牙功能，或尝试重启手机蓝牙。");
        }
    }

    private void registerHidApp() {
        if (hidDevice == null || appRegistered) return;
        if (!hasBluetoothPermissions()) {
            requestBluetoothPermissions();
            return;
        }
        BluetoothHidDeviceAppSdpSettings sdp = new BluetoothHidDeviceAppSdpSettings(
                "VControl",
                "Bluetooth PC Volume Remote",
                "VControl",
                BluetoothHidDevice.SUBCLASS1_NONE,
                REPORT_DESCRIPTOR
        );
        try {
            boolean accepted = hidDevice.registerApp(sdp, null, null, getMainExecutor(), hidCallback);
            if (!accepted) {
                setStatus("注册请求未被接受", "请关闭其他蓝牙遥控/键盘应用后重试。");
            } else {
                setStatus("正在注册 VControl…", "系统正在准备蓝牙多媒体设备。");
            }
        } catch (SecurityException e) {
            requestBluetoothPermissions();
        } catch (Exception e) {
            setStatus("注册失败", "该手机可能不支持蓝牙 HID Device 功能。");
        }
    }

    private void requestDiscoverable() {
        if (!hasBluetoothPermissions()) {
            requestBluetoothPermissions();
            return;
        }
        try {
            Intent discoverable = new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE);
            discoverable.putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300);
            startActivityForResult(discoverable, REQUEST_DISCOVERABLE);
        } catch (SecurityException e) {
            requestBluetoothPermissions();
        }
    }

    private void showBondedDevices() {
        if (bluetoothAdapter == null) {
            toast("此设备没有蓝牙功能");
            return;
        }
        if (!hasBluetoothPermissions()) {
            requestBluetoothPermissions();
            return;
        }
        try {
            Set<BluetoothDevice> bonded = bluetoothAdapter.getBondedDevices();
            if (bonded == null || bonded.isEmpty()) {
                new AlertDialog.Builder(this)
                        .setTitle("没有已配对设备")
                        .setMessage("先点击“开始配对”，然后在电脑的蓝牙设置中添加设备并选择 VControl。配对完成后再回到这里连接。")
                        .setPositiveButton("知道了", null)
                        .show();
                return;
            }
            List<BluetoothDevice> devices = new ArrayList<>(bonded);
            Collections.sort(devices, Comparator.comparing(this::safeName, String.CASE_INSENSITIVE_ORDER));
            String[] labels = new String[devices.size()];
            for (int i = 0; i < devices.size(); i++) labels[i] = safeName(devices.get(i));
            new AlertDialog.Builder(this)
                    .setTitle("选择要连接的电脑")
                    .setItems(labels, (dialog, which) -> connectTo(devices.get(which)))
                    .setNegativeButton("取消", null)
                    .show();
        } catch (SecurityException e) {
            requestBluetoothPermissions();
        }
    }

    private void connectTo(BluetoothDevice device) {
        if (hidDevice == null || !appRegistered) {
            pairingRequested = false;
            beginPairing();
            toast("先启动蓝牙遥控服务，再选择电脑连接");
            return;
        }
        try {
            setStatus("正在请求连接…", safeName(device));
            boolean accepted = hidDevice.connect(device);
            if (!accepted) {
                setStatus("连接请求未被接受", "请确认电脑已配对，并在电脑端打开蓝牙。");
            }
        } catch (SecurityException e) {
            requestBluetoothPermissions();
        } catch (Exception e) {
            setStatus("连接失败", "请在电脑端删除旧配对后重新配对 VControl。");
        }
    }

    private void sendVolume(boolean up) {
        if (connectedDevice == null || hidDevice == null || !appRegistered) {
            toast("尚未连接电脑，请先完成蓝牙配对");
            return;
        }
        final int pulses = stepCount;
        lastAction.setText("已发送：电脑音量" + (up ? "增加" : "减少") + " " + pulses + " 格");
        sendOnePulse(up, pulses, 0);
    }

    private void sendOnePulse(boolean up, int total, int index) {
        if (connectedDevice == null || hidDevice == null || !appRegistered) return;
        int mask = up ? KEY_VOLUME_UP_MASK : KEY_VOLUME_DOWN_MASK;
        try {
            boolean sent = hidDevice.sendReport(connectedDevice, REPORT_ID, new byte[]{(byte) mask});
            if (!sent) {
                setStatus("发送失败", "蓝牙连接可能已中断，请重新连接电脑。");
                return;
            }
            handler.postDelayed(() -> {
                try {
                    if (connectedDevice != null && hidDevice != null && appRegistered) {
                        hidDevice.sendReport(connectedDevice, REPORT_ID, new byte[]{0x00});
                    }
                } catch (Exception ignored) { }
            }, 35);
            if (index + 1 < total) {
                handler.postDelayed(() -> sendOnePulse(up, total, index + 1), 85);
            }
        } catch (SecurityException e) {
            requestBluetoothPermissions();
        } catch (Exception e) {
            setStatus("发送失败", "请检查蓝牙连接状态。");
        }
    }

    private void refreshStatus() {
        if (statusTitle == null) return;
        if (bluetoothAdapter == null) {
            setStatus("设备不支持蓝牙", "VControl 需要支持蓝牙的 Android 手机。");
            return;
        }
        if (!hasBluetoothPermissions()) {
            setStatus("需要蓝牙权限", "点击“开始配对”并允许蓝牙连接和附近设备权限。");
            return;
        }
        try {
            if (!bluetoothAdapter.isEnabled()) {
                setStatus("手机蓝牙未开启", "开启蓝牙后点击“开始配对”。");
                return;
            }
        } catch (SecurityException ignored) { }
        if (connectedDevice != null) {
            setStatus("已连接电脑", "现在可以用手机音量键控制电脑音量。");
        } else if (appRegistered) {
            setStatus("等待电脑连接", "在电脑蓝牙列表中选择 VControl，或连接已配对电脑。");
        } else {
            setStatus("蓝牙已开启", "点击“开始配对”启动 VControl。");
        }
        refreshConnectionLine();
    }

    private void refreshConnectionLine() {
        if (deviceLine == null) return;
        deviceLine.setText(connectedDevice == null
                ? "目标电脑：未连接"
                : "目标电脑：" + safeName(connectedDevice));
        if (chooseDeviceButton != null) chooseDeviceButton.setEnabled(hasBluetoothPermissions());
    }

    private void setStatus(String title, String detail) {
        if (statusTitle != null) statusTitle.setText(title);
        if (statusDetail != null) statusDetail.setText(detail);
        refreshConnectionLine();
    }

    private boolean hasBluetoothPermissions() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true;
        return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestBluetoothPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            requestPermissions(new String[]{
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.BLUETOOTH_ADVERTISE
            }, REQUEST_PERMISSIONS);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_PERMISSIONS) {
            boolean allGranted = true;
            for (int result : grantResults) if (result != PackageManager.PERMISSION_GRANTED) allGranted = false;
            if (allGranted) beginPairing();
            else setStatus("蓝牙权限未授予", "需要允许“附近设备”权限才能连接电脑。");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_ENABLE_BLUETOOTH) {
            if (resultCode == RESULT_OK) { setTemporaryBluetoothName(); ensureHidProfile(); }
            else setStatus("蓝牙未开启", "开启蓝牙后才能连接电脑。");
        } else if (requestCode == REQUEST_DISCOVERABLE) {
            if (resultCode > 0) {
                new AlertDialog.Builder(this)
                        .setTitle("现在到电脑上配对")
                        .setMessage("手机已进入可被发现状态（最长 5 分钟）。\n\nWindows：设置 → 蓝牙和设备 → 添加设备 → 蓝牙 → 选择 VControl。\n\n配对成功后，回到 VControl，点击“连接已配对电脑”。请保持本应用在前台运行。")
                        .setPositiveButton("打开手机蓝牙设置", (d, w) -> {
                            try { startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)); }
                            catch (Exception ignored) { }
                        })
                        .setNegativeButton("知道了", null)
                        .show();
                lastAction.setText("正在等待电脑搜索并配对 VControl（5 分钟内有效）");
            } else {
                setStatus("未开启可发现模式", "请允许手机被附近蓝牙设备发现，然后重试。");
            }
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int keyCode = event.getKeyCode();
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                if (event.getRepeatCount() == 0) sendVolume(keyCode == KeyEvent.KEYCODE_VOLUME_UP);
            }
            // Consume both down/up events so Android does not change the phone's own volume.
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private void registerBluetoothReceiver() {
        IntentFilter filter = new IntentFilter();
        filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        filter.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        try {
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(bluetoothReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(bluetoothReceiver, filter);
            receiverRegistered = true;
        } catch (Exception ignored) { }
    }

    @Override
    protected void onDestroy() {
        if (receiverRegistered) {
            try { unregisterReceiver(bluetoothReceiver); } catch (Exception ignored) { }
        }
        restoreBluetoothName();
        if (hidDevice != null && bluetoothAdapter != null) {
            // Android automatically unregisters the HID app when it is no longer foreground.
            try { bluetoothAdapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, hidDevice); }
            catch (Exception ignored) { }
        }
        super.onDestroy();
    }

    private String safeName(BluetoothDevice device) {
        try {
            String name = device.getName();
            return (name == null || name.trim().isEmpty()) ? "蓝牙设备" : name;
        } catch (SecurityException e) {
            return "已配对设备";
        }
    }

    private LinearLayout card() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(17), dp(16), dp(17), dp(16));
        box.setBackground(roundRect(0xFFFFFFFF, dp(18), 0xFFE9EEF6, dp(1)));
        return box;
    }

    private TextView text(String value, int sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(value);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return tv;
    }

    private Button bigButton(String symbol, String caption, int background, int foreground) {
        Button b = new Button(this);
        b.setText(symbol + "\n" + caption);
        b.setTextSize(18);
        b.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        b.setTextColor(foreground);
        b.setAllCaps(false);
        b.setGravity(Gravity.CENTER);
        b.setBackground(roundRect(background, dp(18), background == 0xFFFFFFFF ? 0xFFE3E9F2 : background, dp(1)));
        b.setElevation(dp(1));
        return b;
    }

    private Button actionButton(String label, boolean primary) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(14);
        b.setAllCaps(false);
        b.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        b.setTextColor(primary ? 0xFFFFFFFF : 0xFF25344E);
        b.setBackground(roundRect(primary ? 0xFF2563EB : 0xFFF1F5FA, dp(13), primary ? 0xFF2563EB : 0xFFE0E7F0, dp(1)));
        return b;
    }

    private GradientDrawable roundRect(int fill, int radius, int stroke, int strokeWidth) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(radius);
        if (strokeWidth > 0) drawable.setStroke(strokeWidth, stroke);
        return drawable;
    }

    private LinearLayout.LayoutParams params(int width, int height) {
        return new LinearLayout.LayoutParams(width, height);
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
