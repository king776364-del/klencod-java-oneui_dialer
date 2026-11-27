package com.example.oneuidialer;

import android.Manifest;
import android.app.Activity;
import android.app.role.RoleManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.telecom.TelecomManager;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.AdapterView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity implements View.OnClickListener {

    private static final int REQ_PERMS = 100;
    private static final int REQ_VIDEO = 101;
    private static final int REQ_ROLE = 102;
    private static final int REQ_CALL = 103;

    private static final String PREFS = "oneui_dialer_prefs";
    private static final String KEY_VIDEO = "bg_video_uri";
    private static final String KEY_TTS = "tts_enabled";

    /** نموذج جهة اتصال بسيط */
    static class Contact {
        String name;
        String number;
        boolean starred;
    }

    private final List<Contact> allContacts = new ArrayList<Contact>();
    private final List<Contact> shown = new ArrayList<Contact>();
    private ContactAdapter adapter;

    private final View[] pages = new View[3];
    private final TextView[] navItems = new TextView[3];
    private int currentPage = 0;

    private boolean onlyFavorites = false;
    private String query = "";
    private final StringBuilder dial = new StringBuilder();

    private TextView txtTitle, txtDial, txtEmpty, txtVideoName, tabAll, tabFav;
    private View drawerOverlay;
    private VideoView videoPreview;
    private Switch switchTts;

    private SharedPreferences prefs;
    private TextToSpeech tts;
    private boolean ttsReady = false;

    private String pendingNumber;
    private String pendingName;

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);

        bindViews();
        buildKeypad();
        setupContactsList();
        setupTts();
        loadPreview();

        showPage(0);
        requestBasicPermissions();
        loadContacts();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (currentPage == 2) {
            try {
                if (videoPreview.getVisibility() == View.VISIBLE) videoPreview.start();
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        try {
            if (videoPreview != null && videoPreview.isPlaying()) videoPreview.pause();
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        if (tts != null) {
            try {
                tts.stop();
                tts.shutdown();
            } catch (Exception ignored) {
            }
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (drawerOverlay.getVisibility() == View.VISIBLE) {
            closeDrawer();
        } else if (currentPage != 0) {
            showPage(0);
        } else {
            super.onBackPressed();
        }
    }

    // ------------------------------------------------------------------ views

    private void bindViews() {
        txtTitle = (TextView) findViewById(R.id.txtTitle);
        txtDial = (TextView) findViewById(R.id.txtDial);
        txtEmpty = (TextView) findViewById(R.id.txtEmpty);
        txtVideoName = (TextView) findViewById(R.id.txtVideoName);
        tabAll = (TextView) findViewById(R.id.tabAll);
        tabFav = (TextView) findViewById(R.id.tabFav);
        drawerOverlay = findViewById(R.id.drawerOverlay);
        videoPreview = (VideoView) findViewById(R.id.videoPreview);
        switchTts = (Switch) findViewById(R.id.switchTts);

        pages[0] = findViewById(R.id.pageContacts);
        pages[1] = findViewById(R.id.pageKeypad);
        pages[2] = findViewById(R.id.pageSettings);

        navItems[0] = (TextView) findViewById(R.id.navContacts);
        navItems[1] = (TextView) findViewById(R.id.navKeypad);
        navItems[2] = (TextView) findViewById(R.id.navSettings);

        int[] clickable = {
                R.id.btnMenu, R.id.drawerOverlay, R.id.drawerContacts, R.id.drawerKeypad,
                R.id.drawerSettings, R.id.navContacts, R.id.navKeypad, R.id.navSettings,
                R.id.tabAll, R.id.tabFav, R.id.btnCall, R.id.btnBackspace,
                R.id.btnDefaultDialer, R.id.btnPickVideo, R.id.btnTestTts
        };
        for (int i = 0; i < clickable.length; i++) {
            findViewById(clickable[i]).setOnClickListener(this);
        }

        findViewById(R.id.btnBackspace).setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                dial.setLength(0);
                txtDial.setText("");
                return true;
            }
        });

        EditText edtSearch = (EditText) findViewById(R.id.edtSearch);
        edtSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                query = s == null ? "" : s.toString().trim();
                applyFilter();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        switchTts.setChecked(prefs.getBoolean(KEY_TTS, false));
        switchTts.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                prefs.edit().putBoolean(KEY_TTS, checked).apply();
            }
        });

        updateTabs();
    }

    @Override
    public void onClick(View v) {
        int id = v.getId();
        if (id == R.id.btnMenu) {
            openDrawer();
        } else if (id == R.id.drawerOverlay) {
            closeDrawer();
        } else if (id == R.id.drawerContacts || id == R.id.navContacts) {
            showPage(0);
            closeDrawer();
        } else if (id == R.id.drawerKeypad || id == R.id.navKeypad) {
            showPage(1);
            closeDrawer();
        } else if (id == R.id.drawerSettings || id == R.id.navSettings) {
            showPage(2);
            closeDrawer();
        } else if (id == R.id.tabAll) {
            onlyFavorites = false;
            updateTabs();
            applyFilter();
        } else if (id == R.id.tabFav) {
            onlyFavorites = true;
            updateTabs();
            applyFilter();
        } else if (id == R.id.btnCall) {
            if (dial.length() == 0) {
                Toast.makeText(this, R.string.enter_number, Toast.LENGTH_SHORT).show();
            } else {
                String number = dial.toString();
                placeCall(number, nameForNumber(number));
            }
        } else if (id == R.id.btnBackspace) {
            if (dial.length() > 0) {
                dial.deleteCharAt(dial.length() - 1);
                txtDial.setText(dial.toString());
            }
        } else if (id == R.id.btnDefaultDialer) {
            requestDefaultDialer();
        } else if (id == R.id.btnPickVideo) {
            pickVideo();
        } else if (id == R.id.btnTestTts) {
            speak(getString(R.string.tts_test_text), true);
        }
    }

    private void showPage(int index) {
        currentPage = index;
        for (int i = 0; i < pages.length; i++) {
            pages[i].setVisibility(i == index ? View.VISIBLE : View.GONE);
            navItems[i].setBackgroundResource(i == index ? R.drawable.pill_nav_active : 0);
        }
        if (index == 0) txtTitle.setText(R.string.title_contacts);
        else if (index == 1) txtTitle.setText(R.string.title_keypad);
        else txtTitle.setText(R.string.title_settings);

        hideKeyboard();
        if (index == 2) {
            try {
                if (videoPreview.getVisibility() == View.VISIBLE) videoPreview.start();
            } catch (Exception ignored) {
            }
        }
    }

    private void openDrawer() {
        hideKeyboard();
        drawerOverlay.setVisibility(View.VISIBLE);
    }

    private void closeDrawer() {
        drawerOverlay.setVisibility(View.GONE);
    }

    private void hideKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            View focus = getCurrentFocus();
            if (imm != null && focus != null) imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
        } catch (Exception ignored) {
        }
    }

    private void updateTabs() {
        tabAll.setBackgroundResource(onlyFavorites ? 0 : R.drawable.pill_nav_active);
        tabFav.setBackgroundResource(onlyFavorites ? R.drawable.pill_nav_active : 0);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    // ------------------------------------------------------------------ keypad

    private void buildKeypad() {
        LinearLayout grid = (LinearLayout) findViewById(R.id.keypadGrid);
        String[][] rows = {
                {"1", "2", "3"},
                {"4", "5", "6"},
                {"7", "8", "9"},
                {"*", "0", "#"}
        };

        View.OnClickListener keyListener = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Object tag = v.getTag();
                if (tag != null && dial.length() < 30) {
                    dial.append(tag.toString());
                    txtDial.setText(dial.toString());
                }
            }
        };

        for (int r = 0; r < rows.length; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            grid.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

            for (int c = 0; c < rows[r].length; c++) {
                TextView key = new TextView(this);
                key.setText(rows[r][c]);
                key.setTag(rows[r][c]);
                key.setTextSize(28);
                key.setTextColor(0xFFFFFFFF);
                key.setGravity(android.view.Gravity.CENTER);
                key.setBackgroundResource(R.drawable.pill_key_dark);
                key.setClickable(true);
                key.setFocusable(true);
                key.setOnClickListener(keyListener);

                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
                int m = dp(5);
                lp.setMargins(m, m, m, m);
                row.addView(key, lp);
            }
        }
    }

    // ------------------------------------------------------------------ contacts

    private void setupContactsList() {
        adapter = new ContactAdapter();
        ListView list = (ListView) findViewById(R.id.listContacts);
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (position >= 0 && position < shown.size()) {
                    Contact c = shown.get(position);
                    placeCall(c.number, c.name);
                }
            }
        });
    }

    private boolean hasPerm(String p) {
        return Build.VERSION.SDK_INT < 23
                || checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestBasicPermissions() {
        if (Build.VERSION.SDK_INT < 23) return;
        String[] wanted = {
                Manifest.permission.CALL_PHONE,
                Manifest.permission.READ_CONTACTS,
                Manifest.permission.READ_PHONE_STATE
        };
        List<String> need = new ArrayList<String>();
        for (int i = 0; i < wanted.length; i++) {
            if (!hasPerm(wanted[i])) need.add(wanted[i]);
        }
        if (!need.isEmpty()) {
            requestPermissions(need.toArray(new String[0]), REQ_PERMS);
        }
    }

    private void loadContacts() {
        if (!hasPerm(Manifest.permission.READ_CONTACTS)) {
            txtEmpty.setText(R.string.empty_no_permission);
            applyFilter();
            return;
        }
        txtEmpty.setText(R.string.empty_contacts);

        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<Contact> loaded = new ArrayList<Contact>();
                Cursor cursor = null;
                try {
                    cursor = getContentResolver().query(
                            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                            new String[]{
                                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                                    ContactsContract.CommonDataKinds.Phone.STARRED
                            },
                            null, null, null);
                    if (cursor != null) {
                        int iName = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME);
                        int iNum = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER);
                        int iStar = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.STARRED);
                        while (cursor.moveToNext()) {
                            Contact c = new Contact();
                            c.name = iName >= 0 && cursor.getString(iName) != null ? cursor.getString(iName) : "";
                            c.number = iNum >= 0 && cursor.getString(iNum) != null ? cursor.getString(iNum) : "";
                            c.starred = iStar >= 0 && cursor.getInt(iStar) == 1;
                            if (c.number.length() > 0) loaded.add(c);
                        }
                    }
                } catch (Exception ignored) {
                } finally {
                    if (cursor != null) cursor.close();
                }

                Collections.sort(loaded, new Comparator<Contact>() {
                    @Override
                    public int compare(Contact a, Contact b) {
                        return a.name.compareToIgnoreCase(b.name);
                    }
                });

                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        allContacts.clear();
                        allContacts.addAll(loaded);
                        applyFilter();
                    }
                });
            }
        }).start();
    }

    private void applyFilter() {
        shown.clear();
        String q = query.toLowerCase(Locale.getDefault());
        for (int i = 0; i < allContacts.size(); i++) {
            Contact c = allContacts.get(i);
            if (onlyFavorites && !c.starred) continue;
            if (q.length() > 0
                    && !c.name.toLowerCase(Locale.getDefault()).contains(q)
                    && !c.number.contains(q)) continue;
            shown.add(c);
        }
        adapter.notifyDataSetChanged();
        txtEmpty.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private String digitsOnly(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= '0' && ch <= '9') sb.append(ch);
        }
        return sb.toString();
    }

    private String nameForNumber(String number) {
        String d = digitsOnly(number);
        if (d.length() == 0) return number;
        for (int i = 0; i < allContacts.size(); i++) {
            Contact c = allContacts.get(i);
            if (digitsOnly(c.number).equals(d)) return c.name;
        }
        return number;
    }

    private class ContactAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return shown.size();
        }

        @Override
        public Object getItem(int position) {
            return shown.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View row = convertView;
            if (row == null) {
                row = LayoutInflater.from(MainActivity.this)
                        .inflate(R.layout.item_contact, parent, false);
            }
            Contact c = shown.get(position);
            TextView avatar = (TextView) row.findViewById(R.id.txtAvatar);
            TextView name = (TextView) row.findViewById(R.id.txtName);
            TextView number = (TextView) row.findViewById(R.id.txtNumber);

            String title = c.name.length() > 0 ? c.name : c.number;
            avatar.setText(title.substring(0, 1).toUpperCase());
            name.setText(title);
            number.setText(c.number);
            return row;
        }
    }

    // ------------------------------------------------------------------ calling

    private void placeCall(String number, String displayName) {
        if (number == null || number.trim().length() == 0) {
            Toast.makeText(this, R.string.enter_number, Toast.LENGTH_SHORT).show();
            return;
        }
        if (!hasPerm(Manifest.permission.CALL_PHONE)) {
            pendingNumber = number;
            pendingName = displayName;
            if (Build.VERSION.SDK_INT >= 23) {
                requestPermissions(new String[]{Manifest.permission.CALL_PHONE}, REQ_CALL);
            }
            return;
        }

        if (prefs.getBoolean(KEY_TTS, false)) {
            String who = (displayName == null || displayName.length() == 0) ? number : displayName;
            speak(getString(R.string.tts_calling, who), false);
        }

        try {
            Intent i = new Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number.trim(), null));
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, R.string.call_failed, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMS) {
            loadContacts();
        } else if (requestCode == REQ_CALL) {
            boolean granted = grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (granted && pendingNumber != null) {
                placeCall(pendingNumber, pendingName);
            } else {
                Toast.makeText(this, R.string.call_permission_needed, Toast.LENGTH_SHORT).show();
            }
            pendingNumber = null;
            pendingName = null;
        }
    }

    // ------------------------------------------------------------------ default dialer

    private void requestDefaultDialer() {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                RoleManager rm = (RoleManager) getSystemService(Context.ROLE_SERVICE);
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_DIALER)) {
                    if (rm.isRoleHeld(RoleManager.ROLE_DIALER)) {
                        Toast.makeText(this, R.string.default_already, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_DIALER), REQ_ROLE);
                    return;
                }
            }
            if (Build.VERSION.SDK_INT >= 23) {
                Intent i = new Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER);
                i.putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, getPackageName());
                startActivityForResult(i, REQ_ROLE);
                return;
            }
        } catch (Exception ignored) {
        }
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS));
        } catch (Exception e) {
            Toast.makeText(this, R.string.default_failed, Toast.LENGTH_LONG).show();
        }
    }

    // ------------------------------------------------------------------ background video

    private void pickVideo() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("video/*");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(i, REQ_VIDEO);
        } catch (Exception e) {
            try {
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.setType("video/*");
                startActivityForResult(i, REQ_VIDEO);
            } catch (Exception e2) {
                Toast.makeText(this, R.string.video_pick_failed, Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_VIDEO && resultCode == RESULT_OK
                && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(
                        uri, data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {
            }
            prefs.edit().putString(KEY_VIDEO, uri.toString()).apply();
            loadPreview();
        }
    }

    private void loadPreview() {
        String saved = prefs.getString(KEY_VIDEO, null);
        if (saved == null) {
            videoPreview.setVisibility(View.GONE);
            txtVideoName.setText(R.string.video_none);
            return;
        }
        try {
            videoPreview.setVisibility(View.VISIBLE);
            videoPreview.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override
                public void onPrepared(MediaPlayer mp) {
                    try {
                        mp.setLooping(true);
                        mp.setVolume(0f, 0f);
                        mp.start();
                    } catch (Exception ignored) {
                    }
                }
            });
            videoPreview.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer mp, int what, int extra) {
                    videoPreview.setVisibility(View.GONE);
                    txtVideoName.setText(R.string.video_none);
                    return true; // يمنع ظهور نافذة "لا يمكن تشغيل الفيديو"
                }
            });
            videoPreview.setVideoURI(Uri.parse(saved));
            txtVideoName.setText(R.string.video_selected);
        } catch (Exception e) {
            videoPreview.setVisibility(View.GONE);
            txtVideoName.setText(R.string.video_none);
        }
    }

    // ------------------------------------------------------------------ text to speech

    private void setupTts() {
        try {
            tts = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
                @Override
                public void onInit(int status) {
                    if (status == TextToSpeech.SUCCESS) {
                        int r = tts.setLanguage(new Locale("ar"));
                        ttsReady = (r != TextToSpeech.LANG_MISSING_DATA
                                && r != TextToSpeech.LANG_NOT_SUPPORTED);
                        if (!ttsReady) {
                            // نرجع للغة الجهاز الافتراضية بدل الفشل
                            ttsReady = tts.setLanguage(Locale.getDefault()) >= 0;
                        }
                    }
                }
            });
        } catch (Exception e) {
            ttsReady = false;
        }
    }

    private void speak(String text, boolean showErrors) {
        if (tts == null || !ttsReady) {
            if (showErrors) Toast.makeText(this, R.string.tts_unavailable, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "dialer_tts");
        } catch (Exception ignored) {
        }
    }
}
