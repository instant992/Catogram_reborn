package org.telegram.ui;

import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.LocaleController;

public enum CatSwipe {
    REPLY(ChatActivity.OPTION_REPLY, R.string.Reply, 0),
    COPY(ChatActivity.OPTION_COPY, R.string.Copy, R.drawable.msg_copy),
    FORWARD(ChatActivity.OPTION_FORWARD, R.string.Forward, R.drawable.msg_forward),
    SAVE(ChatActivity.OPTION_SAVE_MESSAGE, R.string.AddToSavedMessages, R.drawable.msg_saved),
    TRANSLATE(ChatActivity.OPTION_TRANSLATE, R.string.TranslateMessage, R.drawable.msg_translate),
    EDIT(ChatActivity.OPTION_EDIT, R.string.Edit, R.drawable.msg_edit),
    OFF(-1, R.string.Disable, 0);

    final int option, title, icon;
    CatSwipe(int option, int title, int icon) {
        this.option = option;
        this.title = title;
        this.icon = icon;
    }
    public String label() { return LocaleController.getString(title); }
    private static String key(boolean out) { return out ? "catSwipeOut" : "catSwipeIn"; }
    public static CatSwipe get(boolean out) {
        String name = MessagesController.getGlobalMainSettings().getString(key(out), "REPLY");
        try { return valueOf(name); } catch (IllegalArgumentException ex) { return REPLY; }
    }
    public void save(boolean out) {
        MessagesController.getGlobalMainSettings().edit().putString(key(out), name()).apply();
    }
}
