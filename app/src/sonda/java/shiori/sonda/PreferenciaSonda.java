package shiori.sonda;

import android.content.Context;

import androidx.preference.EditTextPreference;

final class PreferenciaSonda extends EditTextPreference {
    boolean cambiada;

    PreferenciaSonda(Context context) {
        super(context);
    }

    @Override
    public void setText(String text) {
        super.setText(text);
        cambiada = true;
    }
}
