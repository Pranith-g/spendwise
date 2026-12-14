package com.pranith.spendwise;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Arrays;

/** Screen to type or speak a new expense. */
public class AddExpenseActivity extends Activity {
    private static final int VOICE_REQUEST = 1;

    private final CategoryDetector detector = new CategoryDetector();
    private EditText amountInput;
    private EditText noteInput;
    private Spinner categorySpinner;
    private TextView autoHint;
    /** True once the user picks a category by hand, so we stop changing it. */
    private boolean chosenByUser = false;

    @SuppressLint("ClickableViewAccessibility")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_add);
        Ui.fitSystemBars(findViewById(R.id.root), findViewById(R.id.header));

        amountInput = findViewById(R.id.amountInput);
        noteInput = findViewById(R.id.noteInput);
        categorySpinner = findViewById(R.id.categorySpinner);
        autoHint = findViewById(R.id.autoHint);

        ArrayAdapter<String> categories = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, ExpenseFactory.CATEGORIES);
        categories.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        categorySpinner.setAdapter(categories);
        categorySpinner.setSelection(indexOf(OtherExpense.NAME));
        categorySpinner.setOnTouchListener((v, event) -> {
            chosenByUser = true;
            autoHint.setText("");
            return false;
        });

        noteInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable text) {
                autoSelect(text.toString());
            }
        });

        findViewById(R.id.backButton).setOnClickListener(v -> finish());
        findViewById(R.id.voiceButton).setOnClickListener(v -> startVoice());
        findViewById(R.id.saveButton).setOnClickListener(v -> save());
    }

    private static int indexOf(String category) {
        return Arrays.asList(ExpenseFactory.CATEGORIES).indexOf(category);
    }

    private void autoSelect(String note) {
        if (chosenByUser) {
            return;
        }
        String category = detector.detect(note);
        categorySpinner.setSelection(indexOf(category));
        autoHint.setText(category.equals(OtherExpense.NAME)
                ? "" : "Auto selected: " + category);
    }

    private void startVoice() {
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN");
        intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "Say: pizza 200");
        try {
            startActivityForResult(intent, VOICE_REQUEST);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "Voice typing is not available on this device",
                    Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != VOICE_REQUEST || resultCode != RESULT_OK || data == null) {
            return;
        }
        ArrayList<String> heard =
                data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
        if (heard == null || heard.isEmpty()) {
            return;
        }
        VoiceParser.Result result = VoiceParser.parse(heard.get(0));
        if (!result.getAmount().isEmpty()) {
            amountInput.setText(result.getAmount());
        }
        chosenByUser = false;
        noteInput.setText(result.getNote());
    }

    private void save() {
        try {
            double amount = ExpenseFactory.parseAmount(amountInput.getText().toString());
            Expense expense = ExpenseFactory.create(
                    (String) categorySpinner.getSelectedItem(), 0, amount,
                    noteInput.getText().toString(), System.currentTimeMillis());
            try (ExpenseDatabase database = new ExpenseDatabase(this)) {
                database.add(expense);
            }
            finish();
        } catch (InvalidExpenseException e) {
            amountInput.setError(e.getMessage());
            amountInput.requestFocus();
        }
    }
}
