package io.github.sundaram2021.tapwing.probe;

import android.app.Activity;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;

/** A separate, disposable Android app bundled only in the test APK. Never opens a real account. */
public final class ControlsActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(20,100,20,0);
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText("Library");
        panel.addView(button);
        EditText editor = new EditText(this);
        editor.setShowSoftInputOnFocus(false);
        editor.setContentDescription("Notes");
        editor.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                if ("Bluebird".contentEquals(s)) button.setText("Bluebird entered");
            }
        });
        panel.addView(editor);
        Button blocked = new Button(this);
        blocked.setText("Delete");
        panel.addView(blocked);
        setContentView(panel);
        editor.requestFocus();
        button.setOnClickListener(v -> {
            if (button.getText().toString().equals("Bluebird entered")) openChapters();
            else button.setText("Books");
        });
    }

    private void openChapters() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        Button chapter = new Button(this);
        chapter.setText("Chapter");
        chapter.setAllCaps(false);
        panel.addView(chapter);
        // Place the final control beyond the first viewport.
        android.widget.ScrollView viewport = new android.widget.ScrollView(this);
        viewport.addView(panel);
        panel.addView(new android.view.View(this), -1, getResources().getDisplayMetrics().heightPixels);
        Button last = new Button(this);
        last.setAllCaps(false);
        last.setText("Appendix");
        panel.addView(last);
        setContentView(viewport);
    }
}
