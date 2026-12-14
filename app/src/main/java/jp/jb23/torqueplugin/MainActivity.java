package jp.jb23.torqueplugin;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.TextView;
import android.view.View;

public class MainActivity extends Activity {
    private static final int FUEL_LOG_PERMISSION = 107, FUEL_LOG_FOLDER = 108;
    private TextView status;
    private TextView fuelStatus;
    private Button fuelBaseline;
    private Button fuelInvalid;
    private Button fuelFullTank;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            android.content.SharedPreferences fuel =
                    getSharedPreferences("jm23_fuel", MODE_PRIVATE);
            int fullTankCount = fuel.getInt("full_tank_count", 0);
            boolean baselineSet = fuel.getBoolean("full_tank_baseline_set", false);
            double tankCapacity = Double.longBitsToDouble(fuel.getLong("tank_capacity_liters_bits", Double.doubleToRawLongBits(40.0)));
            double coefficient = Double.longBitsToDouble(fuel.getLong("liters_per_open_minute_bits", Double.doubleToRawLongBits(0.0)));
            double lastLiters = Double.longBitsToDouble(fuel.getLong("calibration_last_liters_bits", Double.doubleToRawLongBits(Double.NaN)));
            double fuelUsed = Double.longBitsToDouble(fuel.getLong("fuel_used_liters_bits", Double.doubleToRawLongBits(Double.NaN)));
            double fuelRemaining = Double.longBitsToDouble(fuel.getLong("fuel_remaining_liters_bits", Double.doubleToRawLongBits(Double.NaN)));
            double fuelPercent = Double.longBitsToDouble(fuel.getLong("fuel_remaining_percent_bits", Double.doubleToRawLongBits(Double.NaN)));

            boolean intervalInvalid = fuel.getBoolean("calibration_interval_invalid", false);
            String lastAction = fuel.getString("fuel_last_action", "");
            String fuelCountText = fullTankCount + "/5";
            String fuelLitersText = Double.isNaN(lastLiters)
                    ? "null"
                    : String.format(java.util.Locale.US, "%.2f L", lastLiters);
            String coefficientText = coefficient > 0.0
                    ? String.format(java.util.Locale.US, "%.6f L/min", coefficient)
                    : "null";
            fuelBaseline.setEnabled(true);
            fuelInvalid.setEnabled(baselineSet && fullTankCount < 5 && !intervalInvalid);
            fuelFullTank.setEnabled(true);
            String calibrationState = !baselineSet
                    ? "NOT STARTED"
                    : (fullTankCount >= 5 ? "COMPLETE" : "CALIBRATING");
            String usedText = Double.isNaN(fuelUsed) ? "--" : String.format(java.util.Locale.US, "%.2f L", fuelUsed);
            String remainingText = Double.isNaN(fuelRemaining) ? "--" : String.format(java.util.Locale.US, "%.2f L", fuelRemaining);
            String percentText = Double.isNaN(fuelPercent) ? "--" : String.format(java.util.Locale.US, "%.1f%%", fuelPercent);

            fuelStatus.setText(
                    "Fuel CAL " + fuelCountText + " " + calibrationState
                    + "  |  Last " + fuelLitersText
                    + "  |  Active " + coefficientText
                    + "  |  Tank " + String.format(java.util.Locale.US, "%.1f L", tankCapacity)
                    + "  |  Used " + usedText
                    + "  |  Remain " + remainingText
                    + "  |  " + percentText
                    + (intervalInvalid ? "\nCURRENT INTERVAL INVALID" : "")
                    + (lastAction.isEmpty() ? "" : "\n" + lastAction));

            String log = getSharedPreferences("debug", MODE_PRIVATE).getString("log", "");

            android.content.SharedPreferences rx =
                    getSharedPreferences("jm23_rx_test", MODE_PRIVATE);

            long rxCount = rx.getLong("rx_count", 0L);
            long lastRx = rx.getLong("last_rx_time", 0L);

            String rxInfo =
                    "ECU RX Count: " + rxCount + "\n" +
                    "Last RX: " + (lastRx == 0L
                            ? "none"
                            : new java.text.SimpleDateFormat(
                                    "HH:mm:ss",
                                    java.util.Locale.getDefault()
                              ).format(new java.util.Date(lastRx))) +
                    "\n\n";

            status.setText(rxInfo +
                    (log.isEmpty() ? "No debug data yet. Press START." : log));
            handler.postDelayed(this, 300);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_main);
        status = findViewById(R.id.status);
        fuelStatus = findViewById(R.id.fuel_status);
        fuelBaseline = findViewById(R.id.fuel_baseline);
        fuelInvalid = findViewById(R.id.fuel_invalid);
        fuelInvalid.setEnabled(false);
        fuelFullTank = findViewById(R.id.fuel_full_tank);
        Button fuelTank39 = findViewById(R.id.fuel_tank_39);
        Button fuelTank40 = findViewById(R.id.fuel_tank_40);
        Button fuelTank41 = findViewById(R.id.fuel_tank_41);

        Button start = findViewById(R.id.start);
        Button stop = findViewById(R.id.stop);
        Button clear = findViewById(R.id.clear);

        fuelInvalid.setOnClickListener(v -> {
            new android.app.AlertDialog.Builder(this)
                    .setTitle("Invalidate calibration interval")
                    .setMessage("Exclude the current fill interval. Previous valid fills will be retained.")
                    .setNegativeButton("CANCEL", null)
                    .setPositiveButton("INVALIDATE", (dialog, which) ->
                            sendFuelAction("jp.jb23.torqueplugin.ACTION_FUEL_INVALIDATE", Double.NaN))
                    .show();
        });

        fuelBaseline.setOnClickListener(v -> {
            new android.app.AlertDialog.Builder(this)
                    .setTitle("Fuel calibration")
                    .setMessage("Use only after a full tank fill. Reset the five-fill calibration? The active coefficient, if any, will be kept until the new calibration completes.")
                    .setNegativeButton("CANCEL", null)
                    .setPositiveButton("RESET / START", (dialog, which) -> {
                        Intent i = new Intent(this, BridgeService.class);
                        i.setAction("jp.jb23.torqueplugin.ACTION_FUEL_BASELINE");
                        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
                    })
                    .show();
        });


        fuelTank39.setOnClickListener(v -> sendFuelTankCapacity(39.0));
        fuelTank40.setOnClickListener(v -> sendFuelTankCapacity(40.0));
        fuelTank41.setOnClickListener(v -> sendFuelTankCapacity(41.0));

        fuelFullTank.setOnClickListener(v -> {
            android.content.SharedPreferences fuel = getSharedPreferences("jm23_fuel", MODE_PRIVATE);
            boolean baselineSet = fuel.getBoolean("full_tank_baseline_set", false);
            int count = fuel.getInt("full_tank_count", 0);
            boolean invalid = fuel.getBoolean("calibration_interval_invalid", false);
            if (!baselineSet || count >= 5 || invalid) {
                sendFuelAction("jp.jb23.torqueplugin.ACTION_FUEL_FULL_TANK", Double.NaN);
                return;
            }

            android.widget.EditText input = new android.widget.EditText(this);
            input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
                    | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
            input.setHint("Fill liters (e.g. 28.50)");
            android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this)
                    .setTitle("Full tank calibration")
                    .setView(input)
                    .setNegativeButton("CANCEL", null)
                    .setPositiveButton("RECORD", null)
                    .create();
            dialog.setOnShowListener(d -> dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                    .setOnClickListener(button -> {
                        try {
                            double liters = Double.parseDouble(input.getText().toString().trim());
                            if (Double.isNaN(liters) || Double.isInfinite(liters) || liters <= 0.0) {
                                input.setError("Enter a positive fill volume");
                                return;
                            }
                            sendFuelAction("jp.jb23.torqueplugin.ACTION_FUEL_FULL_TANK", liters);
                            dialog.dismiss();
                        } catch (NumberFormatException e) {
                            input.setError("Enter a valid fill volume");
                        }
                    }));
            dialog.show();
        });

        start.setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 100);
            }
            getSharedPreferences("debug", MODE_PRIVATE).edit().putString("log", "").apply();
            Intent i = new Intent(this, BridgeService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        });

        stop.setOnClickListener(v -> stopService(new Intent(this, BridgeService.class)));
        clear.setOnClickListener(v -> {
            getSharedPreferences("debug", MODE_PRIVATE).edit().clear().apply();
            getSharedPreferences("jm23_rx_test", MODE_PRIVATE).edit().clear().apply();
        });
        findViewById(R.id.fuel_log_setup).setOnClickListener(v -> configureFuelLog());
        findViewById(R.id.back_to_menu).setOnClickListener(v -> finish());
        applyPage(getIntent().getStringExtra("jm23_page"));
    }

    private void configureFuelLog() {
        if (Build.VERSION.SDK_INT <= 29) {
            if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, FUEL_LOG_PERMISSION);
                return;
            }
            publishFuelLogs();
        } else {
            Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            try { startActivityForResult(picker, FUEL_LOG_FOLDER); }
            catch (RuntimeException e) { showLogResult(e.toString()); }
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == FUEL_LOG_PERMISSION) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) publishFuelLogs();
            else showLogResult("Storage permission denied. Internal journal retained.");
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != FUEL_LOG_FOLDER || resultCode != RESULT_OK || data == null) return;
        try {
            FuelCsvLogger.selectFolder(this, data.getData(), data.getFlags());
            publishFuelLogs();
        } catch (RuntimeException e) { showLogResult(e.toString()); }
    }

    private void publishFuelLogs() {
        new Thread(() -> {
            String result = new FuelCsvLogger(this).publishAll();
            runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) showLogResult(result); });
        }, "JM23-fuel-export").start();
    }

    private void showLogResult(String text) {
        new android.app.AlertDialog.Builder(this).setTitle("Fuel CSV")
                .setMessage(text).setPositiveButton("OK", null).show();
    }

    private void applyPage(String page) {
        if (!"diagnostics".equals(page) && !"settings".equals(page)) page = "fuel";
        findViewById(R.id.fuel_panel).setVisibility("fuel".equals(page) ? View.VISIBLE : View.GONE);
        findViewById(R.id.diagnostics_panel).setVisibility("diagnostics".equals(page) ? View.VISIBLE : View.GONE);
        findViewById(R.id.settings_panel).setVisibility("settings".equals(page) ? View.VISIBLE : View.GONE);
        ((TextView) findViewById(R.id.page_title)).setText(
                "fuel".equals(page) ? "Fuel Management" :
                "diagnostics".equals(page) ? "Diagnostics" : "Settings");
    }

    private void sendFuelAction(String action, double liters) {
        Intent i = new Intent(this, BridgeService.class);
        i.setAction(action);
        i.putExtra("liters", liters);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
    }

    private void sendFuelTankCapacity(double capacity) {
        Intent i = new Intent(this, BridgeService.class);
        i.setAction("jp.jb23.torqueplugin.ACTION_FUEL_TANK_CAPACITY");
        i.putExtra("capacity", capacity);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
    }

    @Override protected void onResume() { super.onResume(); handler.post(refresh); }
    @Override protected void onPause() { handler.removeCallbacks(refresh); super.onPause(); }
}
