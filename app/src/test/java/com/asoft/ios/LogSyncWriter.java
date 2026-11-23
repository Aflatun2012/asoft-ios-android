package com.asoft.ios;

import java.io.FileOutputStream;
import java.io.IOException;

/**
 * The writer process of LogSyncTest: appends numbered lines to a file with one unbuffered write each, like QEMU
 * does to its logs, and reports the number of each line on stdout after its write returned.
 */
public class LogSyncWriter {
    public static void main(String[] a) throws IOException, InterruptedException {
        try (FileOutputStream out = new FileOutputStream(a[0], true)) {
            for (long n = 1; ; n++) {
                out.write(("line " + n + "\n").getBytes("US-ASCII"));
                System.out.println(n);
                System.out.flush();
                Thread.sleep(2);
            }
        }
    }
}
