package com.vyran.mod;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Now Playing HUD: whatever Windows' media controls report (YouTube in a browser, Spotify, ...). One hidden
 * PowerShell process reads them every 1.5 s while the module is on, and quits when the game does.
 */
public final class NowPlaying {
    private static final String SCRIPT = """
            $ErrorActionPreference='SilentlyContinue'
            [Console]::OutputEncoding=[Text.Encoding]::UTF8
            Add-Type -AssemblyName System.Runtime.WindowsRuntime
            $asTask=([System.WindowsRuntimeSystemExtensions].GetMethods()|?{$_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1'})[0]
            function Await($op,$t){$k=$asTask.MakeGenericMethod($t).Invoke($null,@($op));$k.Wait(-1)|Out-Null;$k.Result}
            [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager,Windows.Media.Control,ContentType=WindowsRuntime]|Out-Null
            $mgr=Await ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager]::RequestAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager])
            while($true){
              if(-not (Get-Process -Id PARENT -EA 0)){exit}
              $s=$null
              foreach($x in $mgr.GetSessions()){ if($x.GetPlaybackInfo().PlaybackStatus -eq 'Playing'){$s=$x;break} }
              if(-not $s){$s=$mgr.GetCurrentSession()}
              if($s){
                $p=Await ($s.TryGetMediaPropertiesAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties])
                $t=$s.GetTimelineProperties()
                $f=@($s.SourceAppUserModelId,$s.GetPlaybackInfo().PlaybackStatus,$p.Title,$p.Artist,[int]$t.Position.TotalSeconds,[int]$t.EndTime.TotalSeconds,$t.LastUpdatedTime.ToUnixTimeMilliseconds())
                [Console]::Out.WriteLine((($f|%{"$_" -replace "[`t`r`n]",' '}) -join "`t"))
              } else { [Console]::Out.WriteLine('none') }
              [Console]::Out.Flush()
              Start-Sleep -Milliseconds 1500
            }
            """;

    private static Process process;
    private static volatile String app = "", title = "", artist = "";
    private static volatile boolean playing;
    private static volatile long position, duration, updatedAt;

    private NowPlaying() {}

    /** Starts or stops the reader to match the module switch. Called every tick. */
    static void tick() {
        boolean want = VyranConfig.on("Now Playing") && System.getProperty("os.name", "").startsWith("Windows");
        if (want && process == null) start();
        if (!want && process != null) {
            process.destroy();
            process = null;
            title = "";
        }
    }

    private static void start() {
        String script = SCRIPT.replace("PARENT", Long.toString(ProcessHandle.current().pid()));
        String encoded = Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE));
        try {
            process = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden",
                    "-ExecutionPolicy", "Bypass", "-EncodedCommand", encoded).redirectErrorStream(true).start();
        } catch (Exception e) {
            System.err.println("[VYRAN] Now Playing unavailable: " + e);
            VyranConfig.toggle("Now Playing");
            return;
        }
        Process p = process;
        Runtime.getRuntime().addShutdownHook(new Thread(p::destroy));
        Thread reader = new Thread(() -> {
            try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = in.readLine()) != null; ) read(line);
            } catch (Exception ignored) {
            }
        }, "VYRAN Now Playing");
        reader.setDaemon(true);
        reader.start();
    }

    private static void read(String line) {
        String[] f = line.split("\t", -1);
        if (f.length < 7) {
            if (line.equals("none")) title = "";
            return;
        }
        app = appName(f[0]);
        playing = f[1].equals("Playing");
        title = f[2].trim();
        artist = f[3].trim();
        try {
            position = Long.parseLong(f[4]) * 1000;
            duration = Long.parseLong(f[5]) * 1000;
            updatedAt = Long.parseLong(f[6]);
        } catch (NumberFormatException e) {
            duration = 0;
        }
    }

    private static String appName(String id) {
        String s = id.toLowerCase();
        if (s.contains("msedge")) return "Edge";
        if (s.contains("chrome")) return "Chrome";
        if (s.contains("firefox")) return "Firefox";
        if (s.contains("opera")) return "Opera";
        if (s.contains("brave")) return "Brave";
        if (s.contains("spotify")) return "Spotify";
        int bang = id.indexOf('!');
        String n = bang > 0 ? id.substring(bang + 1) : id;
        return n.endsWith(".exe") ? n.substring(0, n.length() - 4) : n;
    }

    static void draw(GuiGraphicsExtractor g, Font font, int screenWidth) {
        String t = title;
        if (!VyranConfig.on("Now Playing") || t.isEmpty()) return;
        int w = 170, x = screenWidth - w - 4, y = 4;
        boolean bar = duration > 0;
        int h = 34 + (bar ? 6 : 0);
        g.fill(x, y, x + w, y + h, VyranMod.PANEL);
        g.fill(x, y, x + 2, y + h, VyranMod.ACCENT);
        String head = (playing ? "NOW PLAYING" : "PAUSED") + " \u00b7 " + app;
        g.text(font, fit(font, head, w - 12), x + 7, y + 4, VyranMod.ACCENT, false);
        g.text(font, fit(font, t, w - 12), x + 7, y + 14, 0xFFFFFFFF, false);
        g.text(font, fit(font, artist, w - 12), x + 7, y + 24, 0xFFAAAAAA, false);
        if (bar) {
            long pos = position + (playing ? Math.max(0, System.currentTimeMillis() - updatedAt) : 0);
            pos = Math.min(pos, duration);
            int bx = x + 7, bw = w - 14, by = y + h - 6;
            g.fill(bx, by, bx + bw, by + 2, 0x55FFFFFF);
            g.fill(bx, by, bx + (int) (bw * pos / duration), by + 2, VyranMod.ACCENT);
        }
    }

    private static String fit(Font font, String s, int max) {
        if (font.width(s) <= max) return s;
        while (!s.isEmpty() && font.width(s + "...") > max) s = s.substring(0, s.length() - 1);
        return s + "...";
    }
}
