package io.github.sundaram2021.tapwing.probe;

import android.app.Activity;
import android.os.Bundle;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** A search box with a labelled IME action and no submit button. */
public final class KeyboardActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(24,150,24,0);
        EditText field = new EditText(this) {
            @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(info);
                if (isFocused()) {
                    AccessibilityNodeInfo.AccessibilityAction enter =
                        AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER;
                    info.removeAction(enter);
                    info.addAction(new AccessibilityNodeInfo.AccessibilityAction(enter.getId(),"Search"));
                }
            }
            @Override public boolean performAccessibilityAction(int id, Bundle extras) {
                if (id == AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId() && isFocused()) {
                    onEditorAction(EditorInfo.IME_ACTION_SEARCH);
                    return true;
                }
                return super.performAccessibilityAction(id,extras);
            }
        };
        field.setSingleLine();
        field.setShowSoftInputOnFocus(false);
        field.setHint("Search");
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        field.setOnEditorActionListener((v,id,event) -> {
            if (id != EditorInfo.IME_ACTION_SEARCH) return false;
            String title = field.getText().toString();
            panel.removeAllViews();
            TextView query = new TextView(this);
            query.setText(title);
            panel.addView(query);
            Button result = new Button(this);
            result.setAllCaps(false);
            result.setText(title.equals("New Delhi") ? "Keyboard result" : "Wrong query");
            panel.addView(result);
            return true;
        });
        panel.addView(field);
        setContentView(panel);
        field.requestFocus();
    }
}
