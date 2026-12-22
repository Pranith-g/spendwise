package com.pranith.spendwise;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * Reads one or more UPI screenshots (or shared receipt text) with offline ML Kit OCR,
 * flags duplicates and non-expense rows, lets the user review/edit, and saves to SQLite.
 */
public class ImportExpensesActivity extends Activity {
    public static final String EXTRA_OPEN_PICKER = "open_picker";
    public static final String EXTRA_YEAR = "year";
    public static final String EXTRA_MONTH = "month";

    private static final int PICK_IMAGES_REQUEST = 101;

    private final UpiScreenshotParser parser = new UpiScreenshotParser();
    private final List<ParsedExpense> items = new ArrayList<>();
    private final StringBuilder rawOcrLog = new StringBuilder();

    private UpiOcrReader ocrReader;
    private ExpenseDatabase database;
    private boolean launchedFromShare = false;
    private boolean pickerOpenedOnce = false;

    private View progressCard;
    private TextView progressText;
    private View toolbarRow;
    private TextView summaryText;
    private TextView toggleAllButton;
    private View itemsScroll;
    private LinearLayout itemsContainer;
    private View emptyState;
    private TextView emptyTitle;
    private TextView emptyHint;
    private View footerBar;
    private TextView saveSelectedButton;
    private View rawTextButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_import);
        Ui.fitSystemBars(findViewById(R.id.root), findViewById(R.id.header));

        database = new ExpenseDatabase(this);
        ocrReader = new UpiOcrReader();

        progressCard = findViewById(R.id.progressCard);
        progressText = findViewById(R.id.progressText);
        toolbarRow = findViewById(R.id.toolbarRow);
        summaryText = findViewById(R.id.summaryText);
        toggleAllButton = findViewById(R.id.toggleAllButton);
        itemsScroll = findViewById(R.id.itemsScroll);
        itemsContainer = findViewById(R.id.itemsContainer);
        emptyState = findViewById(R.id.emptyState);
        emptyTitle = findViewById(R.id.emptyTitle);
        emptyHint = findViewById(R.id.emptyHint);
        footerBar = findViewById(R.id.footerBar);
        saveSelectedButton = findViewById(R.id.saveSelectedButton);
        rawTextButton = findViewById(R.id.rawTextButton);

        findViewById(R.id.backButton).setOnClickListener(v -> finish());
        findViewById(R.id.pickButton).setOnClickListener(v -> openImagePicker());
        findViewById(R.id.addMoreButton).setOnClickListener(v -> openImagePicker());
        findViewById(R.id.manualAddButton).setOnClickListener(v ->
                startActivity(new Intent(this, AddExpenseActivity.class)));
        toggleAllButton.setOnClickListener(v -> toggleSelectAll());
        saveSelectedButton.setOnClickListener(v -> saveSelected());
        rawTextButton.setOnClickListener(v -> showRawTextDialog());

        handleIncomingIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    @Override
    protected void onDestroy() {
        if (ocrReader != null) {
            ocrReader.close();
        }
        if (database != null) {
            database.close();
        }
        super.onDestroy();
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null) {
            render();
            return;
        }
        String action = intent.getAction();
        String type = intent.getType();

        if (Intent.ACTION_SEND.equals(action) && type != null) {
            launchedFromShare = true;
            if (type.startsWith("image/")) {
                Uri uri = getStreamUri(intent);
                if (uri != null) {
                    List<Uri> uris = new ArrayList<>();
                    uris.add(uri);
                    scanImages(uris);
                    return;
                }
            } else if (type.startsWith("text/")) {
                String shared = intent.getStringExtra(Intent.EXTRA_TEXT);
                if (shared != null && !shared.trim().isEmpty()) {
                    appendRawText("Shared text", shared);
                    addParsedResults(parser.parseText(shared, System.currentTimeMillis()));
                    render();
                    return;
                }
            }
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(action) && type != null
                && type.startsWith("image/")) {
            launchedFromShare = true;
            List<Uri> uris = getMultipleStreamUris(intent);
            if (!uris.isEmpty()) {
                scanImages(uris);
                return;
            }
        } else if (intent.getBooleanExtra(EXTRA_OPEN_PICKER, false) && !pickerOpenedOnce) {
            pickerOpenedOnce = true;
            render();
            openImagePicker();
            return;
        }

        render();
    }

    private Uri getStreamUri(Intent intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class);
        }
        return intent.getParcelableExtra(Intent.EXTRA_STREAM);
    }

    private List<Uri> getMultipleStreamUris(Intent intent) {
        ArrayList<Uri> list;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri.class);
        } else {
            list = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
        }
        return list != null ? list : new ArrayList<>();
    }

    private void openImagePicker() {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        pick.setType("image/*");
        pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(pick, PICK_IMAGES_REQUEST);
        } catch (Exception e) {
            Toast.makeText(this, "Could not open photo picker", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_IMAGES_REQUEST || resultCode != RESULT_OK || data == null) {
            return;
        }
        List<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri u = clip.getItemAt(i).getUri();
                if (u != null) {
                    uris.add(u);
                }
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (!uris.isEmpty()) {
            scanImages(uris);
        }
    }

    private void scanImages(List<Uri> uris) {
        progressCard.setVisibility(View.VISIBLE);
        emptyState.setVisibility(View.GONE);
        scanNext(uris, 0, 0);
    }

    private void scanNext(List<Uri> uris, int index, int foundBefore) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        if (index >= uris.size()) {
            progressCard.setVisibility(View.GONE);
            int added = items.size() - foundBefore;
            if (items.isEmpty()) {
                emptyTitle.setText("No transactions found");
                emptyHint.setText("Try a clearer UPI history or payment receipt screenshot. "
                        + "Tap OCR text above to check what was read.");
            } else if (added == 0) {
                Toast.makeText(this, "No new transactions found in the added screenshot",
                        Toast.LENGTH_SHORT).show();
            }
            render();
            return;
        }

        progressText.setText("Reading screenshot " + (index + 1) + " of " + uris.size() + "…");
        Uri uri = uris.get(index);
        ocrReader.read(this, uri, new UpiOcrReader.Callback() {
            @Override
            public void onSuccess(List<UpiScreenshotParser.OcrLine> lines, String rawText) {
                appendRawText("Image " + (index + 1), rawText);
                List<ParsedExpense> parsed = parser.parseLines(lines, System.currentTimeMillis());
                addParsedResults(parsed);
                scanNext(uris, index + 1, foundBefore);
            }

            @Override
            public void onError(String message) {
                Toast.makeText(ImportExpensesActivity.this, message, Toast.LENGTH_LONG).show();
                scanNext(uris, index + 1, foundBefore);
            }
        });
    }

    private void addParsedResults(List<ParsedExpense> parsed) {
        for (ParsedExpense candidate : parsed) {
            boolean dup = database.isDuplicate(candidate) || isDuplicateInBatch(candidate);
            candidate.setDuplicate(dup);
            items.add(candidate);
        }
    }

    private boolean isDuplicateInBatch(ParsedExpense candidate) {
        String ref = candidate.getReferenceId();
        Calendar cCal = Calendar.getInstance();
        cCal.setTimeInMillis(candidate.getTimeMillis());
        String normNote = normalize(candidate.getNote());

        for (ParsedExpense existing : items) {
            if (!ref.isEmpty() && ref.equals(existing.getReferenceId())) {
                return true;
            }
            Calendar eCal = Calendar.getInstance();
            eCal.setTimeInMillis(existing.getTimeMillis());
            boolean sameDay = eCal.get(Calendar.YEAR) == cCal.get(Calendar.YEAR)
                    && eCal.get(Calendar.DAY_OF_YEAR) == cCal.get(Calendar.DAY_OF_YEAR);
            boolean sameAmount = Math.abs(existing.getAmount() - candidate.getAmount()) < 0.01;
            if (sameDay && sameAmount && normalize(existing.getNote()).equals(normNote)) {
                return true;
            }
        }
        return false;
    }

    private static String normalize(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private void appendRawText(String label, String rawText) {
        if (rawText == null || rawText.trim().isEmpty()) {
            return;
        }
        if (rawOcrLog.length() > 0) {
            rawOcrLog.append("\n\n");
        }
        rawOcrLog.append("── ").append(label).append(" ──\n").append(rawText.trim());
    }

    private void render() {
        rawTextButton.setVisibility(rawOcrLog.length() > 0 ? View.VISIBLE : View.GONE);

        if (items.isEmpty()) {
            toolbarRow.setVisibility(View.GONE);
            itemsScroll.setVisibility(View.GONE);
            footerBar.setVisibility(View.GONE);
            if (progressCard.getVisibility() != View.VISIBLE) {
                emptyState.setVisibility(View.VISIBLE);
            }
            return;
        }

        emptyState.setVisibility(View.GONE);
        toolbarRow.setVisibility(View.VISIBLE);
        itemsScroll.setVisibility(View.VISIBLE);
        footerBar.setVisibility(View.VISIBLE);

        itemsContainer.removeAllViews();
        int dupCount = 0;
        for (int i = 0; i < items.size(); i++) {
            final int position = i;
            ParsedExpense item = items.get(i);
            if (item.isDuplicate()) {
                dupCount++;
            }

            View row = getLayoutInflater().inflate(R.layout.item_import_expense, itemsContainer, false);
            CheckBox check = row.findViewById(R.id.itemCheck);
            TextView note = row.findViewById(R.id.itemNote);
            TextView date = row.findViewById(R.id.itemDate);
            TextView amount = row.findViewById(R.id.itemAmount);
            TextView badge = row.findViewById(R.id.itemStatusBadge);
            Spinner spinner = row.findViewById(R.id.itemCategorySpinner);

            note.setText(item.getNote().isEmpty() ? "UPI payment" : item.getNote());
            date.setText(Ui.shortDate(item.getTimeMillis())
                    + (item.isDateFound() ? "" : " (today)"));
            amount.setText(Ui.money(item.getAmount()));

            styleBadge(badge, item);

            check.setOnCheckedChangeListener(null);
            check.setChecked(item.isSelected());
            check.setOnCheckedChangeListener((buttonView, isChecked) -> {
                item.setSelected(isChecked);
                updateFooter();
            });

            ArrayAdapter<String> catAdapter = new ArrayAdapter<>(this,
                    android.R.layout.simple_spinner_item, ExpenseFactory.CATEGORIES);
            catAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            spinner.setAdapter(catAdapter);
            int catIndex = Arrays.asList(ExpenseFactory.CATEGORIES).indexOf(item.getCategory());
            spinner.setSelection(Math.max(0, catIndex), false);
            spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override
                public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                    item.setCategory(ExpenseFactory.CATEGORIES[pos]);
                }

                @Override
                public void onNothingSelected(AdapterView<?> parent) {
                }
            });

            View.OnClickListener editClick = v -> showEditDialog(position);
            row.findViewById(R.id.itemInfo).setOnClickListener(editClick);
            amount.setOnClickListener(editClick);
            row.findViewById(R.id.itemEditHint).setOnClickListener(editClick);

            itemsContainer.addView(row);
        }

        String summary = items.size() + " found";
        if (dupCount > 0) {
            summary += " • " + dupCount + " duplicate" + (dupCount > 1 ? "s" : "");
        }
        summaryText.setText(summary);
        updateFooter();
    }

    private void styleBadge(TextView badge, ParsedExpense item) {
        String label;
        int bgColor;
        int textColor;
        if (item.isDuplicate()) {
            label = "DUPLICATE";
            bgColor = 0xFFFEF3C7;
            textColor = 0xFFB45309;
        } else if (item.getStatus() == ParsedExpense.Status.FAILED) {
            label = "FAILED";
            bgColor = 0xFFFEE2E2;
            textColor = 0xFFB91C1C;
        } else if (item.getStatus() == ParsedExpense.Status.PENDING) {
            label = "PENDING";
            bgColor = 0xFFFEF3C7;
            textColor = 0xFFB45309;
        } else if (item.getStatus() == ParsedExpense.Status.RECEIVED) {
            label = "RECEIVED";
            bgColor = 0xFFDCFCE7;
            textColor = 0xFF15803D;
        } else {
            label = "NEW";
            bgColor = getColor(R.color.purple_light);
            textColor = getColor(R.color.purple_dark);
        }
        badge.setText(label);
        badge.setBackgroundTintList(ColorStateList.valueOf(bgColor));
        badge.setTextColor(textColor);
    }

    private void updateFooter() {
        int selectedCount = 0;
        double selectedTotal = 0;
        for (ParsedExpense item : items) {
            if (item.isSelected()) {
                selectedCount++;
                selectedTotal += item.getAmount();
            }
        }
        if (selectedCount == 0) {
            saveSelectedButton.setText("Select expenses to save");
            saveSelectedButton.setAlpha(0.5f);
            saveSelectedButton.setEnabled(false);
        } else {
            saveSelectedButton.setText("Save " + selectedCount + " expense"
                    + (selectedCount == 1 ? "" : "s") + " (" + Ui.money(selectedTotal) + ")");
            saveSelectedButton.setAlpha(1f);
            saveSelectedButton.setEnabled(true);
        }
        toggleAllButton.setText(selectedCount == items.size()
                ? getString(R.string.select_none) : getString(R.string.select_all));
    }

    private void toggleSelectAll() {
        boolean allSelected = true;
        for (ParsedExpense item : items) {
            if (!item.isSelected()) {
                allSelected = false;
                break;
            }
        }
        for (ParsedExpense item : items) {
            item.setSelected(!allSelected);
        }
        render();
    }

    private void showEditDialog(int index) {
        ParsedExpense current = items.get(index);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        form.setPadding(pad, pad / 2, pad, 0);

        EditText amountInput = new EditText(this);
        amountInput.setHint("Amount (₹)");
        amountInput.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        amountInput.setText(current.getAmount() == Math.floor(current.getAmount())
                ? String.valueOf((long) current.getAmount())
                : String.valueOf(current.getAmount()));
        form.addView(amountInput);

        EditText noteInput = new EditText(this);
        noteInput.setHint("Note / merchant");
        noteInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        noteInput.setText(current.getNote());
        form.addView(noteInput);

        final long[] pickedTime = {current.getTimeMillis()};
        TextView dateBtn = new TextView(this);
        dateBtn.setPadding(0, pad / 2, 0, pad / 2);
        dateBtn.setTextColor(getColor(R.color.purple_dark));
        dateBtn.setTextSize(15);
        dateBtn.setText("Date: " + Ui.shortDate(pickedTime[0]) + "  (tap to change)");
        dateBtn.setOnClickListener(v -> {
            Calendar cal = Calendar.getInstance();
            cal.setTimeInMillis(pickedTime[0]);
            new DatePickerDialog(this, (picker, y, m, d) -> {
                cal.set(Calendar.YEAR, y);
                cal.set(Calendar.MONTH, m);
                cal.set(Calendar.DAY_OF_MONTH, d);
                pickedTime[0] = cal.getTimeInMillis();
                dateBtn.setText("Date: " + Ui.shortDate(pickedTime[0]) + "  (tap to change)");
            }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH),
                    cal.get(Calendar.DAY_OF_MONTH)).show();
        });
        form.addView(dateBtn);

        new AlertDialog.Builder(this)
                .setTitle("Edit transaction")
                .setView(form)
                .setPositiveButton("Apply", (dialog, which) -> {
                    try {
                        double newAmount = ExpenseFactory.parseAmount(
                                amountInput.getText().toString());
                        ParsedExpense updated = current.withAmount(newAmount);
                        updated.setNote(noteInput.getText().toString());
                        updated.setTimeMillis(pickedTime[0]);
                        updated.setDuplicate(database.isDuplicate(updated));
                        if (!updated.isDuplicate()) {
                            updated.setSelected(current.isSelected());
                        }
                        items.set(index, updated);
                        render();
                    } catch (InvalidExpenseException e) {
                        Toast.makeText(this, e.getMessage(), Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showRawTextDialog() {
        new AlertDialog.Builder(this)
                .setTitle("OCR text read from screenshot")
                .setMessage(rawOcrLog.toString())
                .setPositiveButton("Close", null)
                .show();
    }

    private void saveSelected() {
        String source = launchedFromShare ? "upi_share" : "upi_screenshot";
        long newestSavedTime = 0;
        for (ParsedExpense item : items) {
            if (item.isSelected() && item.getTimeMillis() > newestSavedTime) {
                newestSavedTime = item.getTimeMillis();
            }
        }
        int saved = database.addAllImported(items, source);
        if (saved == 0) {
            Toast.makeText(this, "Nothing saved", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(this, "Saved " + saved + " expense" + (saved == 1 ? "" : "s"),
                Toast.LENGTH_SHORT).show();

        Calendar cal = Calendar.getInstance();
        if (newestSavedTime > 0) {
            cal.setTimeInMillis(newestSavedTime);
        }
        int year = cal.get(Calendar.YEAR);
        int month = cal.get(Calendar.MONTH);

        if (launchedFromShare) {
            Intent home = new Intent(this, MainActivity.class);
            home.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            home.putExtra(EXTRA_YEAR, year);
            home.putExtra(EXTRA_MONTH, month);
            startActivity(home);
        } else {
            Intent result = new Intent();
            result.putExtra(EXTRA_YEAR, year);
            result.putExtra(EXTRA_MONTH, month);
            setResult(RESULT_OK, result);
        }
        finish();
    }
}
