package org.duckassist.app;

import android.content.Context;
import android.text.InputType;
import android.util.AttributeSet;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.webkit.WebView;

/**
 * WebView subclass that preserves keyboard autocorrect and suggestions for
 * non-sensitive text inputs even when a website sets autocorrect="off" or autocomplete="off".
 */
public class DuckWebView extends WebView {

    public DuckWebView(Context context) {
        super(context);
    }

    public DuckWebView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public DuckWebView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    public InputConnection onCreateInputConnection(EditorInfo outAttrs) {
        InputConnection ic = super.onCreateInputConnection(outAttrs);
        if (outAttrs != null) {
            int klass = outAttrs.inputType & InputType.TYPE_MASK_CLASS;
            int variation = outAttrs.inputType & InputType.TYPE_MASK_VARIATION;
            boolean isSensitiveOrNonProse =
                    variation == InputType.TYPE_TEXT_VARIATION_PASSWORD
                    || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                    || variation == InputType.TYPE_TEXT_VARIATION_URI
                    || variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                    || variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS;
            if (klass == InputType.TYPE_CLASS_TEXT && !isSensitiveOrNonProse) {
                outAttrs.inputType &= ~InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
                outAttrs.inputType |= InputType.TYPE_TEXT_FLAG_AUTO_CORRECT;
            }
        }
        return ic;
    }
}
