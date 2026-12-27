package io.github.sundaram2021.tapwing.probe;

import android.app.Activity;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Independent offline app with a delayed search affordance and a second layout for editing. */
public final class CinemaActivity extends Activity {
    private int edits;
    private int submissions;
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(22,120,22,0);
        TextView heading = new TextView(this);
        heading.setTextSize(24);
        heading.setText("Cinema");
        panel.addView(heading);
        Button open = new Button(this);
        open.setAllCaps(false);
        open.setText("Search");
        setContentView(panel);
        panel.postDelayed(() -> panel.addView(open),270);
        open.setOnClickListener(v -> {
            panel.removeView(open);
            EditText field = new EditText(this);
            field.setHint("Search videos");
            field.setShowSoftInputOnFocus(false);
            field.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s,int a,int b,int c) {}
                @Override public void onTextChanged(CharSequence s,int a,int b,int c) { edits++; }
                @Override public void afterTextChanged(Editable s) {}
            });
            panel.addView(field);
            field.requestFocus();
            Button submit = new Button(this);
            submit.setAllCaps(false);
            submit.setText("Search");
            panel.addView(submit);
            submit.setOnClickListener(unused -> {
                submissions++;
                submit.setText(submissions == 1 && edits > 1 && "Golang tutorials".contentEquals(field.getText())
                    ? "Video results" : "Unexpected input");
            });
        });
    }
}
