package io.github.sundaram2021.tapwing.probe;

import android.app.Activity;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;

/** A second, offline screen for real focus, typing and search submission checks. */
public final class SearchActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(20,160,20,0);
        EditText input = new EditText(this);
        input.setHint("Search books");
        input.setShowSoftInputOnFocus(false);
        panel.addView(input);
        Button search = new Button(this);
        search.setAllCaps(false);
        search.setText("Search");
        search.setOnClickListener(v -> search.setText("Dune".contentEquals(input.getText()) ? "Book found" : "Wrong search"));
        panel.addView(search);
        setContentView(panel);
        input.requestFocus();
    }
}
