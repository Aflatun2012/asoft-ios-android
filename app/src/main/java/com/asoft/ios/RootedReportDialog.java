package com.asoft.ios;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Build;
import android.text.InputFilter;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Map;

/**
 * The questions of the rooted mode's "how did it go" report (PortStatusReport), asked here before the report text is made:
 * one row per part of the phone with Works / Partly / Does not work / Did not test (every row starts as Did not test), and one
 * short line. Then the text the issue will carry, which the person reads; "Open on GitHub" opens the prefilled issue, and
 * the app sends nothing. The words and the text are PortStatusReport's; this holds the dialogs.
 */
final class RootedReportDialog {
    private final Activity a;
    private final Runnable then;
    private final Map<String, String> answers = PortStatusReport.allUntested();
    private String note = "";

    private RootedReportDialog(Activity a, Runnable then) {
        this.a = a;
        this.then = then;
    }

    /** Opens the questions; @then runs after the report was opened on GitHub (the page redraws). */
    static void show(Activity a, Runnable then) {
        new RootedReportDialog(a, then).form();
    }

    private int dp(float v) {
        return Ui.dp(a, v);
    }

    private void form() {
        ScrollView scroll = new ScrollView(a);
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(8), dp(20), dp(8));
        scroll.addView(col);
        TextView intro = new TextView(a);
        intro.setText("Say how each part went on this phone. Parts you did not try stay \"Did not test\". The next step shows the report; "
                + "it opens as an issue on GitHub that you read and submit yourself. The app sends nothing.");
        intro.setTextSize(13.5f);
        col.addView(intro);
        for (String row : PortFile.STATUS_ROWS) {
            col.addView(rowView(row));
        }
        EditText line = new EditText(a);
        line.setHint("Anything else? One short line");
        line.setSingleLine(true);
        line.setFilters(new InputFilter[] {new InputFilter.LengthFilter(PortStatusReport.MAX_NOTE)});
        line.setText(note);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(16);
        col.addView(line, lp);
        new AlertDialog.Builder(a)
                .setTitle("How did it go?")
                .setView(scroll)
                .setPositiveButton("Next", (d, w) -> {
                    note = line.getText().toString();
                    preview();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private View rowView(String row) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(0, dp(14), 0, 0);
        TextView name = new TextView(a);
        name.setText(PortStatusReport.label(row));
        name.setTextSize(15);
        name.setTypeface(Ui.MEDIUM);
        r.addView(name);
        RadioGroup g = new RadioGroup(a);
        g.setOrientation(RadioGroup.HORIZONTAL);
        int[] ids = new int[PortStatusReport.WORDS.length];
        for (int i = 0; i < ids.length; i++) {
            RadioButton b = new RadioButton(a);
            b.setId(View.generateViewId());
            b.setText(PortStatusReport.CHOICES[i]);
            b.setTextSize(11f);
            b.setPadding(dp(2), dp(4), dp(4), dp(4));
            ids[i] = b.getId();
            // the two long choices get the room of the two short ones, so that none breaks into three lines
            g.addView(b, new RadioGroup.LayoutParams(0, -2, PortStatusReport.CHOICES[i].length() > 8 ? 1.3f : 0.7f));
        }
        g.check(ids[PortStatusReport.index(answers.get(row))]);
        g.setOnCheckedChangeListener((group, id) -> {
            for (int i = 0; i < ids.length; i++) {
                if (ids[i] == id) {
                    answers.put(row, PortStatusReport.word(i));
                }
            }
        });
        r.addView(g);
        return r;
    }

    private void preview() {
        RootedDevice.Phone ph = RootedDevice.here();
        PortStatusReport.In in = new PortStatusReport.In();
        in.model = ph.model;
        in.device = ph.device;
        in.soc = ph.soc;
        in.android = Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")";
        in.app = CrashReport.appVersion(a);
        in.port = RootedDevice.portOf(ph);
        in.answers = answers;
        in.note = note;
        String title = PortStatusReport.title(in.model);
        String body = PortStatusReport.fit(CrashReport.REPO, in, CrashReport.MAX_URL);
        String url = CrashText.issueUrl(CrashReport.REPO, title, body);
        String left = PortStatusReport.noteLeftOut(note)
                ? "Your line was left out: it looked like it holds a serial number, an address or a phone number.\n\n" : "";
        new AlertDialog.Builder(a)
                .setTitle("This is the report")
                .setMessage("It opens as a new issue on GitHub, where you read it and submit it, or not; the app sends nothing.\n\n"
                        + left + title + "\n\n" + body)
                .setPositiveButton("Open on GitHub", (d, w) -> {
                    new RootedPrefs(a).setReported(System.currentTimeMillis() / 1000);
                    AppLog.note(a, "rooted report: opened on GitHub (" + PortStatusReport.machineLine(answers) + ")");
                    CrashReport.open(a, url);
                    if (then != null) {
                        then.run();
                    }
                })
                .setNegativeButton("Back", (d, w) -> form())
                .show();
    }
}
