<#
.SYNOPSIS
    我叫MT (豆豆MT) 场外助战自动刷「重置激活」属性脚本 (雷电模拟器 ADB + Windows 原生中文 OCR)
.EXAMPLE
    .\auto_zhuzhan.ps1                # 按 config.json 自动刷全部已启用槽位
    .\auto_zhuzhan.ps1 -Slots 1,4     # 只刷已启用的 1 号和 4 号槽位
    .\auto_zhuzhan.ps1 -CheckOnly     # 只连接模拟器检查当前 6 个槽位属性，不消耗勋章
    .\auto_zhuzhan.ps1 -TestOffline   # 使用脚本同级的截图目录离线验证 OCR 与状态识别
#>
param(
    [string]$ConfigPath = (Join-Path $PSScriptRoot "config.json"),
    [string[]]$Slots = @(),
    [switch]$CheckOnly,
    [switch]$TestOffline,
    [switch]$ReadCurrentScreenOnly
)

$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

# ============================================================================
# 1. 加载 Windows WinRT 中文 OCR + 内联编译 C# 图像处理与 ADB 引擎
# ============================================================================
Add-Type -AssemblyName System.Drawing
Add-Type -AssemblyName System.Runtime.WindowsRuntime

$script:AsTaskGeneric = ([System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
    $_.Name -eq 'AsTask' -and
    $_.GetParameters().Count -eq 1 -and
    $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1'
})[0]

function Await-WinRt {
    param($WinRtTask, [Type]$ResultType)
    $asTask = $script:AsTaskGeneric.MakeGenericMethod($ResultType)
    $netTask = $asTask.Invoke($null, @($WinRtTask))
    if (-not $netTask.Wait(10000)) { throw "Windows OCR 超时，操作已停止。" }
    return $netTask.Result
}

[Windows.Graphics.Imaging.SoftwareBitmap, Windows.Graphics.Imaging, ContentType = WindowsRuntime] | Out-Null
[Windows.Graphics.Imaging.BitmapDecoder, Windows.Graphics.Imaging, ContentType = WindowsRuntime] | Out-Null
[Windows.Media.Ocr.OcrEngine, Windows.Foundation, ContentType = WindowsRuntime] | Out-Null
[Windows.Globalization.Language, Windows.Foundation, ContentType = WindowsRuntime] | Out-Null

$script:OcrEngine = $null
foreach ($tag in @("zh-Hans-CN", "zh-CN", "zh-Hans")) {
    try {
        $lang = [Windows.Globalization.Language]::new($tag)
        $eng = [Windows.Media.Ocr.OcrEngine]::TryCreateFromLanguage($lang)
        if ($null -ne $eng) {
            $script:OcrEngine = $eng
            break
        }
    } catch {}
}
if ($null -eq $script:OcrEngine) {
    throw "无法初始化 Windows 简体中文 OCR 引擎 (zh-Hans-CN)。请检查 Windows 简体中文语言包是否已安装。"
}

$csCode = @"
using System;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;

public class MtRawFrame {
    public int Width;
    public int Height;
    public byte[] Rgba; // 4 bytes/pixel: R, G, B, A
}

public class MtCmdResult {
    public int ExitCode;
    public string StdOut;
    public string StdErr;
}

public static class MtEngine {
    public static MtCmdResult RunProcess(string exe, string args, int timeoutMs) {
        var psi = new ProcessStartInfo();
        psi.FileName = exe;
        psi.Arguments = args;
        psi.UseShellExecute = false;
        psi.RedirectStandardOutput = true;
        psi.RedirectStandardError = true;
        psi.CreateNoWindow = true;
        psi.StandardOutputEncoding = Encoding.UTF8;
        psi.StandardErrorEncoding = Encoding.UTF8;

        using (var p = Process.Start(psi)) {
            var outTask = p.StandardOutput.ReadToEndAsync();
            var errTask = p.StandardError.ReadToEndAsync();
            if (!p.WaitForExit(timeoutMs)) {
                try { p.Kill(); } catch {}
                return new MtCmdResult { ExitCode = -1, StdOut = "", StdErr = "TIMEOUT" };
            }
            return new MtCmdResult {
                ExitCode = p.ExitCode,
                StdOut = outTask.Result,
                StdErr = errTask.Result
            };
        }
    }

    public static MtRawFrame CaptureAdbRaw(string adbPath, string device, int timeoutMs) {
        var psi = new ProcessStartInfo();
        psi.FileName = adbPath;
        psi.Arguments = string.IsNullOrEmpty(device) ? "exec-out screencap" : ("-s " + device + " exec-out screencap");
        psi.UseShellExecute = false;
        psi.RedirectStandardOutput = true;
        psi.RedirectStandardError = true;
        psi.CreateNoWindow = true;

        using (var p = Process.Start(psi))
        using (var ms = new MemoryStream(3700000)) {
            var errTask = p.StandardError.ReadToEndAsync();
            var copyTask = p.StandardOutput.BaseStream.CopyToAsync(ms);
            if (!p.WaitForExit(timeoutMs) || !copyTask.Wait(timeoutMs)) {
                try { p.Kill(); } catch {}
                throw new Exception("ADB screencap 超时");
            }
            byte[] raw = ms.ToArray();
            if (p.ExitCode != 0 || raw.Length < 16) {
                throw new Exception("ADB screencap 返回数据异常(" + raw.Length + " bytes): " + errTask.Result);
            }
            int w = BitConverter.ToInt32(raw, 0);
            int h = BitConverter.ToInt32(raw, 4);
            int format = BitConverter.ToInt32(raw, 8);
            if (w != 720 || h != 1280 || (format != 1 && format != 2)) {
                throw new Exception("桌面脚本仅适用 720x1280 RGBA/RGBX 模拟器。当前 " + w + "x" + h + "，格式 " + format);
            }
            int expected = w * h * 4;
            int headerLen = raw.Length - expected;
            // Android screencap header is 12 bytes (Android <= 7) or 16 bytes (Android >= 8)
            if (headerLen != 12 && headerLen != 16) {
                throw new Exception("screencap 尺寸与字节数不匹配: " + w + "x" + h + ", bytes=" + raw.Length);
            }
            byte[] rgba = new byte[expected];
            Buffer.BlockCopy(raw, headerLen, rgba, 0, expected);
            return new MtRawFrame { Width = w, Height = h, Rgba = rgba };
        }
    }

    public static MtRawFrame LoadPngAsRaw(string path) {
        using (var src = new Bitmap(path))
        using (var bmp = new Bitmap(src.Width, src.Height, PixelFormat.Format32bppArgb)) {
            using (var g = Graphics.FromImage(bmp)) {
                g.DrawImage(src, 0, 0, src.Width, src.Height);
            }
            int w = bmp.Width, h = bmp.Height;
            var rect = new Rectangle(0, 0, w, h);
            var bd = bmp.LockBits(rect, ImageLockMode.ReadOnly, PixelFormat.Format32bppArgb);
            byte[] bgra = new byte[w * h * 4];
            Marshal.Copy(bd.Scan0, bgra, 0, bgra.Length);
            bmp.UnlockBits(bd);

            byte[] rgba = new byte[bgra.Length];
            for (int i = 0; i < bgra.Length; i += 4) {
                rgba[i]     = bgra[i + 2];
                rgba[i + 1] = bgra[i + 1];
                rgba[i + 2] = bgra[i];
                rgba[i + 3] = 255;
            }
            return new MtRawFrame { Width = w, Height = h, Rgba = rgba };
        }
    }

    public static void SaveRawAsPng(MtRawFrame frame, string path) {
        string dir = Path.GetDirectoryName(path);
        if (!string.IsNullOrEmpty(dir) && !Directory.Exists(dir)) Directory.CreateDirectory(dir);

        int w = frame.Width, h = frame.Height;
        using (var bmp = new Bitmap(w, h, PixelFormat.Format32bppArgb)) {
            var rect = new Rectangle(0, 0, w, h);
            var bd = bmp.LockBits(rect, ImageLockMode.WriteOnly, PixelFormat.Format32bppArgb);
            byte[] bgra = new byte[w * h * 4];
            byte[] rgba = frame.Rgba;
            for (int i = 0; i < bgra.Length; i += 4) {
                bgra[i]     = rgba[i + 2];
                bgra[i + 1] = rgba[i + 1];
                bgra[i + 2] = rgba[i];
                bgra[i + 3] = 255;
            }
            Marshal.Copy(bgra, 0, bd.Scan0, bgra.Length);
            bmp.UnlockBits(bd);
            bmp.Save(path, ImageFormat.Png);
        }
    }

    // mode 0: 原彩裁剪放大 (公告页/常规弹窗)
    // mode 1: max(R,G) 115..215 反色黑字白底 (助战激活黄/绿/橙红文字，首选)
    // mode 2: max(R,G,B) 130..220 反色黑字白底 (白/黄/绿亮文字，登录页/勋章/导航)
    // mode 3: max(R,G) 95..195 反色黑字白底 (备用增强阈值，复核用)
    public static byte[] CropRegionToPng(MtRawFrame frame, int x, int y, int w, int h, int scale, int mode) {
        if (x < 0) x = 0;
        if (y < 0) y = 0;
        if (x + w > frame.Width) w = frame.Width - x;
        if (y + h > frame.Height) h = frame.Height - y;

        using (var crop = new Bitmap(w, h, PixelFormat.Format32bppArgb)) {
            var rect = new Rectangle(0, 0, w, h);
            var bd = crop.LockBits(rect, ImageLockMode.WriteOnly, PixelFormat.Format32bppArgb);
            byte[] dst = new byte[w * h * 4];
            byte[] src = frame.Rgba;
            int fw = frame.Width;

            for (int row = 0; row < h; row++) {
                int srcRowOff = ((y + row) * fw + x) * 4;
                int dstRowOff = row * w * 4;
                for (int col = 0; col < w; col++) {
                    int si = srcRowOff + col * 4;
                    int di = dstRowOff + col * 4;
                    byte r = src[si];
                    byte g = src[si + 1];
                    byte b = src[si + 2];

                    if (mode == 0) {
                        dst[di] = b; dst[di + 1] = g; dst[di + 2] = r; dst[di + 3] = 255;
                    } else {
                        int m, lo, hi;
                        if (mode == 1) { m = r > g ? r : g; lo = 115; hi = 215; }
                        else if (mode == 2) { m = r > g ? r : g; if (b > m) m = b; lo = 130; hi = 220; }
                        else { m = r > g ? r : g; lo = 95; hi = 195; }

                        int v;
                        if (m <= lo) v = 255;
                        else if (m >= hi) v = 0;
                        else v = 255 - (int)((m - lo) * 255.0 / (hi - lo));

                        byte bv = (byte)v;
                        dst[di] = bv; dst[di + 1] = bv; dst[di + 2] = bv; dst[di + 3] = 255;
                    }
                }
            }
            Marshal.Copy(dst, 0, bd.Scan0, dst.Length);
            crop.UnlockBits(bd);

            int pad = (mode == 0) ? 0 : 20;
            int sw = w * scale;
            int sh = h * scale;
            using (var big = new Bitmap(sw + pad * 2, sh + pad * 2, PixelFormat.Format32bppArgb)) {
                using (var g = Graphics.FromImage(big)) {
                    g.Clear(Color.White);
                    g.InterpolationMode = InterpolationMode.HighQualityBicubic;
                    g.DrawImage(crop, new Rectangle(pad, pad, sw, sh), new Rectangle(0, 0, w, h), GraphicsUnit.Pixel);
                }
                using (var ms = new MemoryStream()) {
                    big.Save(ms, ImageFormat.Png);
                    return ms.ToArray();
                }
            }
        }
    }

    public static double RegionDiffRatio(MtRawFrame a, MtRawFrame b, int x, int y, int w, int h) {
        if (a == null || b == null || a.Width != b.Width || a.Height != b.Height) return 1.0;
        int fw = a.Width;
        byte[] ra = a.Rgba, rb = b.Rgba;
        int changed = 0, total = 0;
        for (int row = y; row < y + h; row += 2) {
            int off = row * fw * 4;
            for (int col = x; col < x + w; col += 2) {
                int i = off + col * 4;
                int diff = Math.Abs(ra[i] - rb[i]) + Math.Abs(ra[i + 1] - rb[i + 1]) + Math.Abs(ra[i + 2] - rb[i + 2]);
                if (diff > 30) changed++;
                total++;
            }
        }
        return total == 0 ? 0.0 : (double)changed / total;
    }

    // 检测游戏断线卡死弹窗 (黑底 Network Connect Error! + 浅灰 ok 按钮)
    public static bool IsNetworkErrorDialog(MtRawFrame f) {
        int fw = f.Width;
        byte[] px = f.Rgba;
        long br = 0, bg = 0, bb = 0; int bn = 0;
        for (int y = 500; y <= 650; y += 10) {
            int off = y * fw * 4;
            for (int x = 55; x <= 130; x += 10) {
                int i = off + x * 4;
                br += px[i]; bg += px[i + 1]; bb += px[i + 2]; bn++;
            }
        }
        if ((br / bn) >= 45 || (bg / bn) >= 45 || (bb / bn) >= 45) return false;
        long gr = 0, gg = 0, gb = 0; int gn = 0;
        for (int y = 705; y <= 770; y += 5) {
            int off = y * fw * 4;
            for (int x = 220; x <= 500; x += 15) {
                int i = off + x * 4;
                gr += px[i]; gg += px[i + 1]; gb += px[i + 2]; gn++;
            }
        }
        int agr = (int)(gr / gn), agg = (int)(gg / gn), agb = (int)(gb / gn);
        return agr >= 190 && agg >= 190 && agb >= 190 && Math.Abs(agr - agb) <= 15;
    }

    // 重置激活弹窗右上角蓝色返回按钮 (648, 348) 颜色检测
    public static bool IsPopupOpen(MtRawFrame f) {
        int fw = f.Width;
        byte[] px = f.Rgba;
        long rSum = 0, gSum = 0, bSum = 0;
        int n = 0;
        for (int y = 338; y <= 358; y += 2) {
            int off = y * fw * 4;
            for (int x = 638; x <= 658; x += 2) {
                int i = off + x * 4;
                rSum += px[i]; gSum += px[i + 1]; bSum += px[i + 2];
                n++;
            }
        }
        int r = (int)(rSum / n), b = (int)(bSum / n);
        if (b < 170 || b - r < 100) return false;
        int dark = 0;
        for (int y = 518; y < 560; y += 4) {
            for (int x = 100; x < 615; x += 4) {
                int i = (y * fw + x) * 4;
                if (px[i] < 70 && px[i + 1] < 60 && px[i + 2] < 60) dark++;
            }
        }
        return dark >= 900;
    }

    public static bool CanContinueRoll(MtRawFrame f) {
        if (!IsPopupOpen(f)) return false;
        int fw = f.Width;
        byte[] px = f.Rgba;
        int brown = 0;
        for (int y = 600; y <= 606; y += 2) {
            for (int x = 420; x <= 514; x += 2) {
                int i = (y * fw + x) * 4;
                if (px[i] - px[i + 2] >= 95) brown++;
            }
        }
        int green = 0, yellow = 0;
        for (int y = 518; y < 560; y += 2) {
            for (int x = 272; x <= 500; x += 2) {
                int i = (y * fw + x) * 4;
                if (px[i + 1] <= 180 || px[i + 2] >= 100) continue;
                if (x < 310 && px[i] < 100) green++;
                if (x >= 410 && px[i] > 180) yellow++;
            }
        }
        return brown >= 100 && green >= 15 && yellow >= 60;
    }

    // 弹窗「保存属性」按钮启用状态检测 (灰色=未刷新，棕色=已有可保存属性)
    public static bool IsSaveButtonEnabled(MtRawFrame f) {
        if (!IsPopupOpen(f)) return false;
        int fw = f.Width;
        byte[] px = f.Rgba;
        long rSum = 0, bSum = 0;
        int n = 0;
        for (int y = 602; y <= 612; y += 2) {
            int off = y * fw * 4;
            for (int x = 180; x <= 210; x += 2) {
                int i = off + x * 4;
                rSum += px[i]; bSum += px[i + 2];
                n++;
            }
        }
        int r = (int)(rSum / n), b = (int)(bSum / n);
        return (r - b) >= 40;
    }

    // 「选择英雄」页右上角蓝色返回按钮 (670, 174)
    public static bool IsHeroSelectBackButtonVisible(MtRawFrame f) {
        int fw = f.Width;
        byte[] px = f.Rgba;
        long rSum = 0, bSum = 0;
        int bluePx = 0, n = 0;
        for (int y = 156; y <= 192; y += 2) {
            int off = y * fw * 4;
            for (int x = 652; x <= 688; x += 2) {
                int i = off + x * 4;
                int r = px[i];
                int b = px[i + 2];
                rSum += r;
                bSum += b;
                if (b >= 150 && (b - r) >= 90) bluePx++;
                n++;
            }
        }
        int ar = (int)(rSum / n), ab = (int)(bSum / n);
        return (ab >= 160 && (ab - ar) >= 100 && bluePx >= 180);
    }

    private static readonly string[] SlotRomanMasks = new string[] {
        "00011101111111100000000001100001111000000000000000000111100000000000000000011110000000000000000001111000000000000000000111100000000000000000011110000000000000000001111000000000000000000111100000000000000000011110000000000000000001111000000000000000000111100000000000000000001010000000000000000011111110000000",
        "00000000000000000000000001111110000111110000000011110000001110000000001110000000111000000000111000000011100000000011100000001110000000001110000000111000000000111000000011100000000011100000001110000000001110000000111000000000111000000011100000000011100000001110000000001101000000111100000000000000000000000000",
        "00000000000000000000000111111011111101111100000111000111100011100000011100011110001110000001110001110000111000000111000111000011100000011100011100001110000001110001110000111000000111000011000011100000011100001100001110000001110000110000111000000101000111100000010000000000000000000000000000000000000000000000",
        "01111110111110001111100011110001111000111100001111000111100011110000111100001110001110000011110000111101111000001111000011110111000000111100000111111100000011110000011111110000000111000000111110000000011100000011111000000001110000000111100000000001000000011100000000100110000001110000000000000000000000000000",
        "00111111100001111110000001111100000011110000000011110000011110000000001111100001111000000000011110000111000000000001111100111100000000000011110011110000000000000111111110000000000000011111111000000000000000111111000000000000000011111000000000000000000101100000000000000000011100000000000000000000110000000000",
        "11111100111111111111000111110001111001111100001111000111000011110000111100111100001110000001110011110000111000000111101110000011100000001111111000001110000000111111100000111000000011111100000011100000000111110000001110000000011110000000111000000000111000000000110000000011000000011011000000000000000000000000"
    };

    // 通过左侧静态罗马数字徽章 (I..VI) 判断当前选中槽位 (1..6)，彻底避免紫框流光动画误判
    public static int GetSelectedSlot(MtRawFrame f) {
        if (IsHeroSelectBackButtonVisible(f)) return 0;
        int fw = f.Width;
        byte[] px = f.Rgba;
        int redCnt = 0;
        for (int y = 775; y <= 815; y += 2) {
            int off = y * fw * 4;
            for (int x = 66; x <= 116; x += 2) {
                int i = off + x * 4;
                if (px[i] > 120 && (px[i] - px[i + 1]) > 35) redCnt++;
            }
        }
        if (redCnt < 220) return 0;

        char[] bits = new char[308];
        int idx = 0;
        for (int y = 781; y <= 807; y += 2) {
            int off = y * fw * 4;
            for (int x = 70; x <= 112; x += 2) {
                int i = off + x * 4;
                bits[idx++] = (px[i] > 190 && px[i + 1] > 170 && px[i + 2] > 170) ? '1' : '0';
            }
        }

        int bestIdx = -1, bestSame = -1, secondSame = -1;
        for (int s = 0; s < 6; s++) {
            string mask = SlotRomanMasks[s];
            int same = 0;
            for (int k = 0; k < 308; k++) {
                if (bits[k] == mask[k]) same++;
            }
            if (same > bestSame) { secondSame = bestSame; bestSame = same; bestIdx = s; }
            else if (same > secondSame) { secondSame = same; }
        }
        return (bestIdx >= 0 && bestSame >= 265 && (bestSame - secondSame) >= 30) ? (bestIdx + 1) : 0;
    }
}
"@

Add-Type -TypeDefinition $csCode -ReferencedAssemblies System.Drawing

# ============================================================================
# 2. 坐标常量 (基准分辨率 720x1280)
# ============================================================================
$script:Coords = @{
    LoginEnterBtn   = @(360, 1110)
    NoticeCloseBtn  = @(356, 950)
    HomeNavBtn        = @(60, 1225)
    HomeZhuzhanBtn    = @(446, 920)
    HeroSelectBackBtn = @(670, 174)
    SlotCenters     = @(
        @(105, 320),
        @(207, 320),
        @(309, 320),
        @(411, 320),
        @(513, 320),
        @(615, 320)
    )
    ResetActivateBtn = @(130, 970)
    PopupSaveBtn     = @(232, 620)
    PopupContinueBtn = @(472, 620)
    PopupCloseBtn    = @(648, 348)
}

# ============================================================================
# 3. 日志与 OCR 封装
# ============================================================================
$script:LogDir = Join-Path $PSScriptRoot "logs"
if (-not (Test-Path $script:LogDir)) { New-Item -ItemType Directory -Path $script:LogDir -Force | Out-Null }
$script:LogFile = Join-Path $script:LogDir ("run_" + (Get-Date -Format "yyyyMMdd_HHmmss") + ".log")

function Write-Log {
    param(
        [string]$Message,
        [ConsoleColor]$Color = [ConsoleColor]::White,
        [switch]$NoFile
    )
    $ts = Get-Date -Format "HH:mm:ss"
    $line = "[$ts] $Message"
    Write-Host $line -ForegroundColor $Color
    if (-not $NoFile -and -not $TestOffline) {
        Add-Content -Path $script:LogFile -Value $line -Encoding UTF8
    }
}

function Invoke-RegionOcr {
    param(
        [MtRawFrame]$Frame,
        [int]$X, [int]$Y, [int]$W, [int]$H,
        [int]$Scale = 2,
        [int]$Mode = 1
    )
    $png = [MtEngine]::CropRegionToPng($Frame, $X, $Y, $W, $H, $Scale, $Mode)
    $ms = New-Object System.IO.MemoryStream(,$png)
    try {
        $ras = [System.IO.WindowsRuntimeStreamExtensions]::AsRandomAccessStream($ms)
        try {
            $dec = Await-WinRt ([Windows.Graphics.Imaging.BitmapDecoder]::CreateAsync($ras)) ([Windows.Graphics.Imaging.BitmapDecoder])
            $bmp = Await-WinRt ($dec.GetSoftwareBitmapAsync()) ([Windows.Graphics.Imaging.SoftwareBitmap])
            try {
                $res = Await-WinRt ($script:OcrEngine.RecognizeAsync($bmp)) ([Windows.Media.Ocr.OcrResult])
            } finally {
                $bmp.Dispose()
            }
            $lines = @()
            foreach ($l in $res.Lines) {
                $clean = ($l.Text -replace '\s+', '')
                if ($clean.Length -gt 0) { $lines += $clean }
            }
            return [PSCustomObject]@{
                Lines  = $lines
                Joined = ($lines -join " | ")
                RawResult = $res
            }
        } finally {
            $ras.Dispose()
        }
    } finally {
        $ms.Dispose()
    }
}

function Normalize-OcrText {
    param([string]$s)
    if ($null -eq $s) { return "" }
    $s = $s -replace '\s+', ''
    $s = $s.Replace('：', ':').Replace('＋', '+').Replace('％', '%').Replace('（', '(').Replace('）', ')')
    $s = $s.Replace('増', '增').Replace('為', '为').Replace('撃', '击')
    return $s
}

function Normalize-AttrName {
    param([string]$a)
    if ([string]::IsNullOrWhiteSpace($a)) { return "" }
    $s = $a.Trim()
    if ($s -match '^物[理埋]{1,2}穿透$') { return "物理穿透" }
    if ($s -match '^物[理埋]{1,2}防御$') { return "物理防御" }
    if ($s -match '^物[理埋]{1,2}[抗坑]性$') { return "物理抗性" }
    if ($s -match '^法术[抗坑]性$') { return "法术抗性" }
    if ($s -eq '初性') { return "韧性" }
    if ($s -match '^暴击伤[害書]$') { return "暴击伤害" }
    if ($s -match '^法[伤仿](加成)?$|^法术伤害$') { return "法伤" }
    if ($s -match '^物[伤仿](加成)?$|^物理伤害$') { return "物伤" }
    if ($s -match '^被治疗$|^受疗$') { return "受疗效果" }
    return $s
}

function Get-AttrLimit {
    param([string]$Attribute)
    switch (Normalize-AttrName $Attribute) {
        '生命' { return 9999 }
        { $_ -in @('暴击伤害', '受疗效果', '物理穿透', '法术穿透', '免伤') } { return 4999 }
        { $_ -in @('物理防御', '法术防御', '暴击', '韧性', '物伤', '法伤', '物理抗性', '法术抗性') } { return 1999 }
        { $_ -in @('命中', '闪避', '治疗') } { return 1499 }
        default { return 0 }
    }
}

function Parse-ActivationLines {
    param([string[]]$Lines)
    $normLines = @($Lines | ForEach-Object { Normalize-OcrText $_ })
    $joined = $normLines -join "`n"

    $hero = ""
    $attr1 = ""
    $effVal = -1
    $attr2 = ""
    $baseVal = -1
    $pct = -1
    $hasPct = $false

    # 第 1 行: 场外激活:可为<英雄>增加<属性><实际数值>
    if ($joined -match '(?:可[为力]|激活:?(?:可[为力]|可|为))(?<hero>.+?)(?:增加|增如)(?<attr>[^\d\r\n+:]+?)(?<val>\d+)') {
        $hero = $Matches['hero'].Trim()
        $attr1 = Normalize-AttrName $Matches['attr']
        $effVal = [int]$Matches['val']
    }

    # 第 2 行: <属性>+<基础数值> X 加成比例<pct>%(已满)
    $line2Candidates = @($normLines | Where-Object { $_ -notmatch '可为|可力|场外激活' })
    $line2Text = ($line2Candidates -join " ")
    if ($line2Text -match '(?<attr>[\u4e00-\u9fa5]{2,6})\+(?<val>\d+)') {
        $attr2 = Normalize-AttrName $Matches['attr']
        $baseVal = [int]$Matches['val']
    } elseif ($line2Text -match '(?<attr>生命|攻击|物[理埋]{1,2}穿透|法术穿透|物[理埋]{1,2}防御|法术防御|暴击|韧性|初性|命中|闪避|免伤|被治疗|治疗)[+\-=]?(?<val>\d+)') {
        $attr2 = Normalize-AttrName $Matches['attr']
        $baseVal = [int]$Matches['val']
    }

    if ($line2Text -match '比例[^\d]{0,2}(?<pct>\d+)%') {
        $pct = [int]$Matches['pct']
        $hasPct = $true
    } elseif ($line2Text -match '(?<pct>\d+)%') {
        $pct = [int]$Matches['pct']
        $hasPct = $true
    }

    $attr = if ($attr2 -ne "") { $attr2 } else { $attr1 }
    $consistent = $false
    if ($hero -ne "" -and $attr1 -eq $attr2 -and $effVal -ge 0 -and $baseVal -gt 0 -and
            $hasPct -and $pct -gt 0 -and $pct -le 50 -and $baseVal -le (Get-AttrLimit $attr) -and
            $joined -notmatch '请点击继续重置') {
        $consistent = [math]::Floor($baseVal * $pct / 100.0) -eq $effVal
    }

    return [PSCustomObject]@{
        Hero         = $hero
        Attr         = $attr
        Attr1        = $attr1
        Attr2        = $attr2
        BaseVal      = $baseVal
        EffVal       = $effVal
        Pct          = $pct
        HasPct       = $hasPct
        IsConsistent = $consistent
        IsWaiting    = ($joined -match '请点击继续重置')
        RawText      = ($normLines -join ' | ')
    }
}

function Read-ActivationRegion {
    param(
        [MtRawFrame]$Frame,
        [int]$X, [int]$Y, [int]$W, [int]$H,
        [switch]$ForceHighPrecision
    )
    if (-not $ForceHighPrecision) {
        $o1 = Invoke-RegionOcr -Frame $Frame -X $X -Y $Y -W $W -H $H -Scale 2 -Mode 1
        $p1 = Parse-ActivationLines -Lines $o1.Lines
        if ($p1.IsConsistent -or $p1.IsWaiting) {
            return $p1
        }
    }
    # 复核模式 1: 3 倍放大 + mode 1
    $o2 = Invoke-RegionOcr -Frame $Frame -X $X -Y $Y -W $W -H $H -Scale 3 -Mode 1
    $p2 = Parse-ActivationLines -Lines $o2.Lines
    if ($p2.IsConsistent -or $p2.IsWaiting) {
        return $p2
    }
    # 复核模式 2: 3 倍放大 + mode 3 (更宽阈值)
    $o3 = Invoke-RegionOcr -Frame $Frame -X $X -Y $Y -W $W -H $H -Scale 3 -Mode 3
    $p3 = Parse-ActivationLines -Lines $o3.Lines
    if ($p3.IsConsistent) { return $p3 }
    if ($p2.Hero -ne "" -and $p2.BaseVal -ge 0) { return $p2 }
    if ($p3.Hero -ne "" -and $p3.BaseVal -ge 0) { return $p3 }
    return $p2
}

function Read-MedalCount {
    param([MtRawFrame]$Frame)
    $o = Invoke-RegionOcr -Frame $Frame -X 520 -Y 1070 -W 200 -H 38 -Scale 2 -Mode 2
    $t = Normalize-OcrText $o.Joined
    if ($t -match '^(?:助战勋章:?)?([0-9]{1,9})$') { return [int]$Matches[1] }
    return -1
}

function Test-RollBudget {
    param([int]$Balance, [int]$Reserve)
    return $Reserve -ge 0 -and $Balance -ge 5 -and ($Balance - 5) -ge $Reserve
}

function Test-SameActivation {
    param($First, $Second)
    return $First.IsConsistent -and $Second.IsConsistent -and $First.Hero -eq $Second.Hero -and
        $First.Attr -eq $Second.Attr -and $First.BaseVal -eq $Second.BaseVal -and
        $First.EffVal -eq $Second.EffVal -and $First.Pct -eq $Second.Pct
}

function Evaluate-Target {
    param($Parsed, $Target)
    $heroOk = $false
    $partial = $false
    foreach ($name in (@($Target.hero) + @($Target.aliases))) {
        if ([string]::IsNullOrWhiteSpace($name)) { continue }
        if ($Parsed.Hero -eq $name -and $name.Length -ge $Target.hero.Length) {
            $heroOk = $true
            break
        }
        if ($Parsed.Hero.Contains($name)) { $partial = $true }
    }
    $attrOk = $Parsed.Attr -eq (Normalize-AttrName $Target.attr)
    $meetsValue = $attrOk -and $Parsed.BaseVal -ge [int]$Target.min_value
    $isHit = $Parsed.IsConsistent -and $heroOk -and $meetsValue
    $isSuspect = -not $Parsed.IsWaiting -and (-not $Parsed.IsConsistent -or
        (-not $heroOk -and $partial -and $meetsValue))

    return [PSCustomObject]@{
        HeroOk    = $heroOk
        AttrOk    = $attrOk
        IsHit     = $isHit
        IsSuspect = $isSuspect
    }
}

# ============================================================================
# 4. ADB 控制函数
# ============================================================================
function Resolve-AdbPath {
    param([string]$ConfiguredPath)
    if (-not [string]::IsNullOrWhiteSpace($ConfiguredPath) -and (Test-Path -LiteralPath $ConfiguredPath -PathType Leaf)) {
        return $ConfiguredPath
    }
    $candidates = @(
        foreach ($sdk in @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, "$env:LOCALAPPDATA\Android\Sdk")) {
            if ($sdk) { Join-Path $sdk 'platform-tools\adb.exe' }
        }
        foreach ($drive in [System.IO.DriveInfo]::GetDrives()) {
            if ($drive.DriveType -ne [System.IO.DriveType]::Fixed -or -not $drive.IsReady) { continue }
            foreach ($relative in 'leidian\LDPlayer64', 'leidian\LDPlayer9', 'leidian\LDPlayer4.0', 'LDPlayer\LDPlayer9') {
                Join-Path $drive.RootDirectory.FullName "$relative\adb.exe"
            }
        }
    )
    foreach ($c in $candidates) {
        if (Test-Path -LiteralPath $c -PathType Leaf) { return $c }
    }
    $cmd = Get-Command adb.exe -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    throw "未找到 adb.exe，请在 config.json 中设置正确的 adb_path。"
}

function Connect-AdbDevice {
    param([string]$AdbPath, [string]$PreferredDevice)
    [MtEngine]::RunProcess($AdbPath, "start-server", 10000) | Out-Null
    for ($try = 0; $try -lt 15; $try++) {
        $res = [MtEngine]::RunProcess($AdbPath, "devices", 5000)
        $lines = $res.StdOut -split "`r?`n" | Where-Object { $_ -match '\s+device$' }
        $devs = @($lines | ForEach-Object { ($_ -split '\s+')[0] })
        if ($devs.Count -gt 0) {
            if (-not [string]::IsNullOrWhiteSpace($PreferredDevice)) {
                if ($devs -contains $PreferredDevice) { return $PreferredDevice }
            } elseif ($devs.Count -gt 1) {
                throw "检测到多个设备，请在 config.json 中用 device 指定模拟器序列号。"
            } else {
                return $devs[0]
            }
        }
        Start-Sleep -Milliseconds 400
    }
    throw "未检测到在线的雷电模拟器 ADB 设备。请确认雷电模拟器已启动且开启了 ADB 调试。"
}

function Invoke-AdbShell {
    param([string]$AdbPath, [string]$Device, [string]$Command, [int]$TimeoutMs = 8000)
    $args = "-s $Device shell $Command"
    return [MtEngine]::RunProcess($AdbPath, $args, $TimeoutMs)
}

function Test-GameFocus {
    param([string]$AdbPath, [string]$Device)
    $res = Invoke-AdbShell $AdbPath $Device "dumpsys window | grep 'mCurrentFocus'"
    return $res.ExitCode -eq 0 -and $res.StdOut -match ([regex]::Escape($script:config.package_name) + '/')
}

function Invoke-Tap {
    param([string]$AdbPath, [string]$Device, [int]$X, [int]$Y)
    if (-not (Test-GameFocus $AdbPath $Device)) { throw "游戏已不在前台，已停止点击。" }
    $r = Invoke-AdbShell -AdbPath $AdbPath -Device $Device -Command "input tap $X $Y" -TimeoutMs 5000
    if ($r.ExitCode -ne 0) {
        throw "ADB tap($X,$Y) 失败: $($r.StdErr)"
    }
}

function Capture-Screen {
    param([string]$AdbPath, [string]$Device)
    return [MtEngine]::CaptureAdbRaw($AdbPath, $Device, 8000)
}

# ============================================================================
# 5. 页面识别与自动导航进入「场外助战」
# ============================================================================
function Detect-PageState {
    param([MtRawFrame]$Frame)
    # 0) 优先检测网络断线/卡死弹窗（半透明遮盖全屏，必须在「场外助战」之前检测）
    if ([MtEngine]::IsNetworkErrorDialog($Frame)) {
        return "NETWORK_ERROR"
    }

    # 1) 场外助战页 (顶部左侧红色标题框「场外助战」)
    $hdr = Invoke-RegionOcr -Frame $Frame -X 5 -Y 155 -W 135 -H 45 -Scale 2 -Mode 2
    if ((Normalize-OcrText $hdr.Joined) -match '场外助战|助战') {
        if ([MtEngine]::IsPopupOpen($Frame)) { return "ZHUZHAN_POPUP" }
        return "ZHUZHAN"
    }
    if (((Normalize-OcrText $hdr.Joined) -match '选择英雄') -or [MtEngine]::IsHeroSelectBackButtonVisible($Frame)) {
        return "HERO_SELECT"
    }

    # 2) 公告页 (原彩识别 公告 / 关闭: 标题字大用 scale=1，关闭按钮用 scale=2)
    $ntTitle = Invoke-RegionOcr -Frame $Frame -X 250 -Y 175 -W 220 -H 75 -Scale 1 -Mode 0
    $ntClose = Invoke-RegionOcr -Frame $Frame -X 230 -Y 905 -W 260 -H 95 -Scale 2 -Mode 0
    if (((Normalize-OcrText $ntTitle.Joined) -match '公告') -and ((Normalize-OcrText $ntClose.Joined) -match '关闭')) {
        return "NOTICE"
    }

    # 3) 首页 (含「场外助战」图标)
    $homeBtn = Invoke-RegionOcr -Frame $Frame -X 370 -Y 925 -W 150 -H 55 -Scale 2 -Mode 2
    if ((Normalize-OcrText $homeBtn.Joined) -match '场外助战') {
        return "HOME"
    }

    # 4) 登录页 (底部「点击选区」/「点击进入游戏」)
    $loginBot = Invoke-RegionOcr -Frame $Frame -X 120 -Y 970 -W 500 -H 180 -Scale 2 -Mode 2
    if ((Normalize-OcrText $loginBot.Joined) -match '选区|进入游戏|永恒守护') {
        return "LOGIN"
    }

    # 5) 游戏内其他界面 (底部导航栏有「主页」)
    $navHome = Invoke-RegionOcr -Frame $Frame -X 10 -Y 1230 -W 115 -H 48 -Scale 2 -Mode 2
    if ((Normalize-OcrText $navHome.Joined) -match '主页') {
        return "INGAME_OTHER"
    }

    return "UNKNOWN"
}

$script:RestartCount = 0
$script:MaxAutoRestarts = 20

function Restart-Game {
    param([string]$AdbPath, [string]$Device, $Config)
    $script:RestartCount++
    if ($script:RestartCount -gt $script:MaxAutoRestarts) {
        throw "自动重启游戏次数已达上限 ($script:MaxAutoRestarts 次)，请检查网络！"
    }
    Write-Log "检测到游戏断线/卡死，正在强制关闭并重启 $($Config.package_name) (第 $script:RestartCount 次恢复)..." -Color Yellow
    Invoke-AdbShell -AdbPath $AdbPath -Device $Device -Command "am force-stop $($Config.package_name)" | Out-Null
    Start-Sleep -Milliseconds 2200
    Invoke-AdbShell -AdbPath $AdbPath -Device $Device -Command "am start -n $($Config.package_name)/$($Config.activity_name)" | Out-Null
    Start-Sleep -Seconds 4
}

function Ensure-ZhuzhanPage {
    param([string]$AdbPath, [string]$Device, $Config)
    $unknownCount = 0
    for ($step = 1; $step -le 35; $step++) {
        # 确保游戏在前台
        if (-not (Test-GameFocus $AdbPath $Device)) {
            Write-Log "游戏未在前台，正在启动 $($Config.package_name)..." -Color Yellow
            Invoke-AdbShell -AdbPath $AdbPath -Device $Device -Command "am start -n $($Config.package_name)/$($Config.activity_name)" | Out-Null
            Start-Sleep -Seconds 3
            continue
        }

        $frame = Capture-Screen -AdbPath $AdbPath -Device $Device
        if ($frame.Width -ne 720 -or $frame.Height -ne 1280) {
            throw "当前模拟器分辨率为 $($frame.Width)x$($frame.Height)，本脚本基准分辨率为 720x1280，请先将雷电模拟器设为 720x1280 竖屏。"
        }

        $state = Detect-PageState -Frame $frame
        switch ($state) {
            "NETWORK_ERROR" {
                Restart-Game -AdbPath $AdbPath -Device $Device -Config $Config
                $unknownCount = 0
            }
            "ZHUZHAN" {
                return $frame
            }
            "ZHUZHAN_POPUP" {
                return $frame
            }
            "HERO_SELECT" {
                Write-Log "检测到【选择英雄】页，点击右上角蓝色返回..." -Color Cyan
                Invoke-Tap $AdbPath $Device $script:Coords.HeroSelectBackBtn[0] $script:Coords.HeroSelectBackBtn[1]
                Start-Sleep -Milliseconds 700
                $unknownCount = 0
            }
            "LOGIN" {
                Write-Log "检测到【登录页】，点击「点击进入游戏」..." -Color Cyan
                Invoke-Tap $AdbPath $Device $script:Coords.LoginEnterBtn[0] $script:Coords.LoginEnterBtn[1]
                Start-Sleep -Seconds 3
                $unknownCount = 0
            }
            "NOTICE" {
                Write-Log "检测到【公告页】，点击「关闭」..." -Color Cyan
                Invoke-Tap $AdbPath $Device $script:Coords.NoticeCloseBtn[0] $script:Coords.NoticeCloseBtn[1]
                Start-Sleep -Milliseconds 1200
                $unknownCount = 0
            }
            "HOME" {
                Write-Log "检测到【首页】，点击「场外助战」..." -Color Cyan
                Invoke-Tap $AdbPath $Device $script:Coords.HomeZhuzhanBtn[0] $script:Coords.HomeZhuzhanBtn[1]
                Start-Sleep -Milliseconds 1500
                $unknownCount = 0
            }
            "INGAME_OTHER" {
                Write-Log "检测到游戏其他页面，点击底部「主页」返回首页..." -Color Cyan
                Invoke-Tap $AdbPath $Device $script:Coords.HomeNavBtn[0] $script:Coords.HomeNavBtn[1]
                Start-Sleep -Milliseconds 1200
                $unknownCount = 0
            }
            default {
                $unknownCount++
                if ($unknownCount -ge 8) {
                    throw "页面无法识别，请手动检查模拟器画面。"
                } else {
                    Write-Log "等待页面加载中 (step=$step)..." -Color DarkGray
                    Start-Sleep -Seconds 2
                }
            }
        }
    }
    throw "多次尝试后仍未能进入【场外助战】页面，请手动检查模拟器界面。"
}

function Assert-ZhuzhanSlot {
    param([MtRawFrame]$Frame, [int]$Slot, [bool]$Popup)
    if ($Slot -lt 1 -or $Slot -gt 6 -or [MtEngine]::GetSelectedSlot($Frame) -ne $Slot -or
            [MtEngine]::IsNetworkErrorDialog($Frame) -or [MtEngine]::IsPopupOpen($Frame) -ne $Popup) {
        throw "槽位 $Slot 或弹窗已变化，请手动检查。"
    }
}

function Invoke-VerifiedTap {
    param([MtRawFrame]$Previous, [int]$Slot, [string]$Button)
    $current = Capture-Screen $script:adbPath $script:device
    $popup = $Button -ne 'ResetActivateBtn'
    Assert-ZhuzhanSlot $current $Slot $popup
    if ([MtEngine]::RegionDiffRatio($Previous, $current, 520, 1070, 200, 38) -gt 0.001 -or
            [MtEngine]::RegionDiffRatio($Previous, $current, 155, 740, 500, 115) -gt 0.001 -or
            ($popup -and [MtEngine]::RegionDiffRatio($Previous, $current, 85, 405, 550, 245) -gt 0.001) -or
            ($Button -eq 'PopupContinueBtn' -and -not [MtEngine]::CanContinueRoll($current)) -or
            ($Button -eq 'PopupSaveBtn' -and -not [MtEngine]::IsSaveButtonEnabled($current))) {
        throw "槽位 $Slot 勋章、属性或按钮已变化，暂停保护。"
    }
    $point = $script:Coords[$Button]
    Invoke-Tap $script:adbPath $script:device $point[0] $point[1]
}

function Close-PopupIfOpen {
    param([MtRawFrame]$Frame)
    if (-not [MtEngine]::IsPopupOpen($Frame)) { return $Frame }
    $slot = [MtEngine]::GetSelectedSlot($Frame)
    Invoke-VerifiedTap $Frame $slot 'PopupCloseBtn'
    for ($i = 0; $i -lt 5; $i++) {
        Start-Sleep -Milliseconds 300
        $f = Capture-Screen $script:adbPath $script:device
        if (-not [MtEngine]::IsPopupOpen($f) -and [MtEngine]::GetSelectedSlot($f) -eq $slot) { return $f }
    }
    throw "无法确认弹窗已关闭。"
}

function Select-ZhuzhanSlot {
    param([string]$AdbPath, [string]$Device, [int]$SlotNum)
    $pt = $script:Coords.SlotCenters[$SlotNum - 1]
    $tapped = $false
    for ($i = 0; $i -lt 8; $i++) {
        $f = Capture-Screen $AdbPath $Device
        $cur = [MtEngine]::GetSelectedSlot($f)
        if ($cur -ne 0) {
            Assert-ZhuzhanSlot $f $cur $false
            if ($cur -eq $SlotNum) { return $f }
            if (-not $tapped) {
                Invoke-Tap $AdbPath $Device $pt[0] $pt[1]
                $tapped = $true
            }
        }
        Start-Sleep -Milliseconds 400
    }
    throw "切换至槽位 $SlotNum 失败。"
}

# ============================================================================
# 6. 离线自检模式 (-TestOffline)
# ============================================================================
function Invoke-OfflineSelfTest {
    $shotRoot = Join-Path $PSScriptRoot "截图"
    Write-Log "========== 开始离线自检 ==========" -Color Cyan
    # 期望值与 Android 回放共用同批次私有夹具，不从待测读数反推。
    $fixture = Join-Path $PSScriptRoot '.local\replay-expected.properties'
    $expected = Get-Content -LiteralPath $fixture -Raw -Encoding UTF8 | ConvertFrom-StringData
    $roll = @($expected.roll -split ',')
    if ($expected.medals -notmatch '^[0-9]+$' -or [int]$expected.medals -lt 5 -or
            $roll.Count -ne 4 -or !$roll[0] -or !$roll[1] -or
            $roll[2] -notmatch '^[1-9][0-9]*$' -or $roll[3] -notmatch '^[0-9]+$') {
        throw "请核实本地回放的 medals 及 roll 期望值。"
    }
    $expectedMedals = [int]$expected.medals

    $navChecks = @(
        @{ File = "登录页.png"; Expect = "LOGIN" },
        @{ File = "公告页.png"; Expect = "NOTICE" },
        @{ File = "首页.png"; Expect = "HOME" },
        @{ File = "助战\助战页-1.png"; Expect = "ZHUZHAN" },
        @{ File = "助战\重置激活.png"; Expect = "ZHUZHAN_POPUP" },
        @{ File = "助战\继续重置.png"; Expect = "ZHUZHAN_POPUP" }
    )

    $allOk = $true
    foreach ($nc in $navChecks) {
        $p = Join-Path $shotRoot $nc.File
        if (-not (Test-Path $p)) { Write-Log "缺少测试文件: $p" -Color Red; $allOk = $false; continue }
        $f = [MtEngine]::LoadPngAsRaw($p)
        $st = Detect-PageState -Frame $f
        $ok = ($st -eq $nc.Expect)
        if (-not $ok) { $allOk = $false }
        Write-Log ("  页面识别 {0,-18} => {1,-14} (期望 {2}) [{3}]" -f $nc.File, $st, $nc.Expect, $(if ($ok) { "PASS" } else { "FAIL" })) -Color $(if ($ok) { "Green" } else { "Red" })
    }

    Write-Log "--- 槽位选中检测 & 底部激活属性解析 ---" -Color Cyan
    for ($s = 1; $s -le 6; $s++) {
        $p = Join-Path $shotRoot "助战\助战页-$s.png"
        $f = [MtEngine]::LoadPngAsRaw($p)
        $sel = [MtEngine]::GetSelectedSlot($f)
        $act = Read-ActivationRegion -Frame $f -X 155 -Y 740 -W 500 -H 115
        $medal = Read-MedalCount -Frame $f
        $ok = ($sel -eq $s -and $act.IsConsistent -and $medal -eq $expectedMedals -and -not [MtEngine]::IsSaveButtonEnabled($f))
        if (-not $ok) { $allOk = $false }
        Write-Log ("  助战页-{0}: 选中={1} 英雄={2} 属性={3}+{4} (实际{5}, {6}%) 一致={7} 勋章={8} [{9}]" -f `
            $s, $sel, $act.Hero, $act.Attr, $act.BaseVal, $act.EffVal, $act.Pct, $act.IsConsistent, $medal, $(if ($ok) { "PASS" } else { "FAIL" })) -Color $(if ($ok) { "Green" } else { "Red" })
    }

    Write-Log "--- 重置弹窗检测 & 弹窗属性解析 ---" -Color Cyan
    $fWait = [MtEngine]::LoadPngAsRaw((Join-Path $shotRoot "助战\重置激活.png"))
    $aWait = Read-ActivationRegion -Frame $fWait -X 85 -Y 405 -W 550 -H 100
    $saveWait = [MtEngine]::IsSaveButtonEnabled($fWait)
    $ok1 = ($aWait.IsWaiting -and (-not $saveWait))
    if (-not $ok1) { $allOk = $false }
    Write-Log ("  重置激活.png: IsWaiting={0} SaveEnabled={1} Raw='{2}' [{3}]" -f $aWait.IsWaiting, $saveWait, $aWait.RawText, $(if ($ok1) { "PASS" } else { "FAIL" })) -Color $(if ($ok1) { "Green" } else { "Red" })

    $fRoll = [MtEngine]::LoadPngAsRaw((Join-Path $shotRoot "助战\继续重置.png"))
    $aRoll = Read-ActivationRegion -Frame $fRoll -X 85 -Y 405 -W 550 -H 100
    $saveRoll = [MtEngine]::IsSaveButtonEnabled($fRoll)
    $diffPopup = [MtEngine]::RegionDiffRatio($fWait, $fRoll, 85, 405, 550, 100)
    $diffMedal = [MtEngine]::RegionDiffRatio($fWait, $fRoll, 520, 1070, 200, 38)
    $ok2 = ((Read-MedalCount $fWait) -eq $expectedMedals -and (Read-MedalCount $fRoll) -eq ($expectedMedals - 5) -and $aRoll.IsConsistent -and $saveRoll -and
            $aRoll.Hero -eq $roll[0] -and $aRoll.Attr -eq $roll[1] -and
            $aRoll.BaseVal -eq [int]$roll[2] -and $aRoll.EffVal -eq [int]$roll[3] -and $diffPopup -gt 0.01)
    if (-not $ok2) { $allOk = $false }
    Write-Log ("  继续重置.png: 英雄={0} 属性={1}+{2} (实际{3}) SaveEnabled={4} PopupDiff={5:P1} MedalDiff={6:P1} [{7}]" -f `
        $aRoll.Hero, $aRoll.Attr, $aRoll.BaseVal, $aRoll.EffVal, $saveRoll, $diffPopup, $diffMedal, $(if ($ok2) { "PASS" } else { "FAIL" })) -Color $(if ($ok2) { "Green" } else { "Red" })

    Write-Log "--- 目标匹配逻辑单元测试 ---" -Color Cyan
    # 使用固定测试目标，用户更改实际刷取配置后仍可重复验证相同样例。
    $mockTargets = @{
        1 = @{ hero = '泰兰妲'; aliases = @('泰兰姐', '泰兰德', '泰兰'); attr = '生命'; min_value = 9900 }
        4 = @{ hero = '深渊怒吼'; attr = '物理穿透'; min_value = 4900 }
        5 = @{ hero = '铜须'; attr = '暴击'; min_value = 1900 }
        6 = @{ hero = '死亡之翼'; attr = '物理穿透'; min_value = 4900 }
    }
    $mockCases = @(
        @{ Slot = 1; Lines = @("场外激活:可为泰兰妲增加生命4956", "生命+9912X加成比例50%(已满)"); ExpectHit = $true },
        @{ Slot = 1; Lines = @("场外激活:可为泰兰姐增加生命4969", "生命+9939X加成比例50%(已满)"); ExpectHit = $true },
        @{ Slot = 1; Lines = @("场外激活:可为泰兰德增加生命4999", "生命+9999X加成比例50%(已满)"); ExpectHit = $true },
        @{ Slot = 1; Lines = @("场外激活:可为泰兰妲增加生命4949", "生命+9899X加成比例50%(已满)"); ExpectHit = $false },
        @{ Slot = 4; Lines = @("场外激活:可为深渊怒吼增加物理穿透2475", "物埋穿透+4950X加成比例50%(已满)"); ExpectHit = $true },
        @{ Slot = 4; Lines = @("场外激活:可为深渊怒吼增加法术穿透2490", "法术穿透+4980X加成比例50%(已满)"); ExpectHit = $false },
        @{ Slot = 5; Lines = @("场外激活:可为铜须增加暴击960", "暴击+1920X加成比例50%(已满)"); ExpectHit = $true },
        @{ Slot = 6; Lines = @("场外激活:可为死亡之翼增加物理穿透2450", "物理穿透+4900X加成比例50%(已满)"); ExpectHit = $true }
    )
    foreach ($mc in $mockCases) {
        $tgt = $mockTargets[$mc.Slot]
        $parsed = Parse-ActivationLines -Lines $mc.Lines
        $eval = Evaluate-Target -Parsed $parsed -Target $tgt
        $ok = ($eval.IsHit -eq $mc.ExpectHit)
        if (-not $ok) { $allOk = $false }
        Write-Log ("  槽位{0}测试 ({1} {2}+{3}) => Hit={4} (期望 {5}) [{6}]" -f $mc.Slot, $parsed.Hero, $parsed.Attr, $parsed.BaseVal, $eval.IsHit, $mc.ExpectHit, $(if ($ok) { "PASS" } else { "FAIL" })) -Color $(if ($ok) { "Green" } else { "Red" })
    }

    Assert-ZhuzhanSlot $fWait 1 $true
    Assert-ZhuzhanSlot $fRoll 1 $true
    if (-not [MtEngine]::CanContinueRoll($fWait) -or -not [MtEngine]::CanContinueRoll($fRoll)) {
        throw "费用文字或重置按钮检查失败。"
    }
    # 本地替身只记录坐标。即使收到误点击请求也不访问设备。
    $recorded = [System.Collections.Generic.List[string]]::new()
    function Capture-Screen { return $simulated }
    function Invoke-Tap {
        param($AdbPath, $Device, $X, $Y)
        $recorded.Add("$X,$Y")
    }
    $simulated = $fWait
    Invoke-VerifiedTap $fWait 1 'PopupContinueBtn'
    foreach ($test in @(
        @{ Current = $fWait; Slot = 2; Button = 'PopupContinueBtn' },
        @{ Current = $fWait; Slot = 1; Button = 'PopupSaveBtn' },
        @{ Current = $fRoll; Slot = 1; Button = 'PopupContinueBtn' }
    )) {
        $simulated = $test.Current
        $blocked = $false
        try { Invoke-VerifiedTap $fWait $test.Slot $test.Button }
        catch { $blocked = $_.Exception.Message -match '已变化' }
        if (-not $blocked) { throw "未拦截错误的点击请求。" }
    }
    if ($recorded.Count -ne 1 -or $recorded[0] -ne '472,620') { throw "点击保护回放异常。" }
    Write-Log "  仅允许当前槽位的有效重置，拦截错槽、禁用保存和过期截图 [PASS]" -Color Green
    if ((Test-RollBudget 54 50) -or (Test-RollBudget -1 0) -or -not (Test-RollBudget 55 50)) {
        throw "保留量检查失败。"
    }
    $target = [pscustomobject]@{ hero = '泰兰妲'; aliases = @('泰兰'); attr = '生命'; min_value = 9900 }
    foreach ($lines in @(
        @("可为新泰兰妲增加生命4950", "生命+9900X50%"),
        @("可为泰兰妲增加生命4950", "生命+9900"),
        @("可为泰兰妲增加生命4951", "生命+9900X50%"),
        @("可为泰兰妲增加生命5000", "生命+10000X50%"),
        @("可为泰兰妲增加生命5049", "生命+9900X51%"),
        @("可为泰兰妲增加生命4950", "物理防御+9900X50%")
    )) {
        $parsed = Parse-ActivationLines $lines
        $eval = Evaluate-Target $parsed $target
        if ($eval.IsHit -or -not $eval.IsSuspect) { throw "未拦截歧义读数: $lines" }
    }
    Write-Log "  待定属性、勋章保留量、属性上限和 OCR 歧义保护 [PASS]" -Color Green

    if ($allOk) {
        Write-Log "========== 离线自检全部通过 (ALL PASS) ==========" -Color Green
    } else {
        throw "离线自检存在失败项，请检查以上输出。"
    }
}

# ============================================================================
# 7. 主流程
# ============================================================================
if ($TestOffline) {
    Invoke-OfflineSelfTest
    exit 0
}

if (-not (Test-Path -LiteralPath $ConfigPath -PathType Leaf)) {
    if ($PSBoundParameters.ContainsKey('ConfigPath')) { throw "指定的配置文件不存在。" }
    if (-not ($CheckOnly -or $ReadCurrentScreenOnly)) {
        throw "请复制 config.example.json 为 config.json，再核对目标、启用槽位和消费上限。"
    }
    $ConfigPath = Join-Path $PSScriptRoot 'config.example.json'
}
$config = Get-Content -LiteralPath $ConfigPath -Raw -Encoding UTF8 | ConvertFrom-Json

if ($config.package_name -notmatch '^[A-Za-z0-9_.]+$' -or $config.activity_name -notmatch '^[A-Za-z0-9_.]+$' -or
        $config.device -notmatch '^[a-zA-Z0-9.:\-_]*$') { throw "无效的游戏或设备配置。" }
foreach ($key in 'min_medals', 'max_rolls_per_slot', 'poll_interval_ms', 'roll_timeout_ms') {
    $value = $config.$key
    if ($null -eq $value -or $value -notmatch '^[0-9]+$' -or $value -gt [int]::MaxValue) {
        throw "配置 $key 须为非负整数。"
    }
}
if ($config.poll_interval_ms -lt 1 -or $config.roll_timeout_ms -le $config.poll_interval_ms -or
        $config.post_roll_settle_ms -lt 0) { throw "刷新等待时间配置无效。" }

$seenSlots = @{}
foreach ($t in $config.targets) {
    if ($t.slot -notmatch '^[1-6]$' -or $seenSlots.ContainsKey([int]$t.slot) -or
            $t.enabled -isnot [bool] -or [string]::IsNullOrWhiteSpace($t.hero) -or
            $t.min_value -notmatch '^[1-9][0-9]*$' -or [int]$t.min_value -gt (Get-AttrLimit $t.attr)) {
        throw "目标槽位重复、越界或目标属性无效。槽位=$($t.slot)"
    }
    $seenSlots[[int]$t.slot] = $true
}
if ($seenSlots.Count -eq 0) { throw "未配置目标槽位。" }

# 兼容 PowerShell 直接调用和 bat 传入的逗号分隔字符串。
if ($Slots.Count -gt 0) {
    $Slots = @($Slots -split ',')
    foreach ($s in $Slots) {
        if ($s -notmatch '^[1-6]$') { throw "无效槽位: $s" }
    }
}

$adbPath = Resolve-AdbPath -ConfiguredPath $config.adb_path
$device = Connect-AdbDevice -AdbPath $adbPath -PreferredDevice $config.device
Write-Log "已连接 ADB 设备" -Color Green
# 启动游戏前先检查是否为受支持的模拟器分辨率。
$initial = Capture-Screen $adbPath $device

if ($ReadCurrentScreenOnly) {
    $f = $initial
    $st = Detect-PageState -Frame $f
    Write-Log "当前屏幕分辨率: $($f.Width)x$($f.Height), 识别页面状态: $st" -Color Green
    if ($st -eq "ZHUZHAN" -or $st -eq "ZHUZHAN_POPUP") {
        $sel = [MtEngine]::GetSelectedSlot($f)
        $bot = Read-ActivationRegion -Frame $f -X 155 -Y 740 -W 500 -H 115
        $medal = Read-MedalCount -Frame $f
        Write-Log "当前选中槽位=$sel, 底部属性=$($bot.Hero) $($bot.Attr)+$($bot.BaseVal) (实际$($bot.EffVal)), 助战勋章=$medal" -Color Cyan
    }
    exit 0
}

# 筛选目标槽位
$activeTargets = @($config.targets | Where-Object { $_.enabled -eq $true })
if ($Slots.Count -gt 0) {
    $activeTargets = @($activeTargets | Where-Object { $Slots -contains [string]$_.slot })
}
if ($activeTargets.Count -eq 0 -and -not $CheckOnly) {
    Write-Log "没有启用的目标槽位，脚本退出。" -Color Yellow
    exit 0
}

Write-Log "目标清单:" -Color Cyan
foreach ($t in $activeTargets) {
    Write-Log ("  槽位 {0}: {1}  {2} >= {3}" -f $t.slot, $t.hero, $t.attr, $t.min_value) -Color Cyan
}

# 导航至场外助战页
$frame = Ensure-ZhuzhanPage -AdbPath $adbPath -Device $device -Config $config
if ([MtEngine]::IsPopupOpen($frame)) {
    $pending = Read-ActivationRegion $frame 85 405 550 100
    if ([MtEngine]::IsSaveButtonEnabled($frame) -or -not $pending.IsWaiting) {
        throw "已有待处理的重置弹窗，请先手动确认。"
    }
    $frame = Close-PopupIfOpen $frame
}

if ($CheckOnly) {
    Write-Log "========== [只读模式] 检查全部 6 个槽位当前属性 ==========" -Color Cyan
    $medals = Read-MedalCount -Frame $frame
    Write-Log "当前助战勋章: $medals" -Color Yellow
    foreach ($t in $config.targets) {
        $f = Select-ZhuzhanSlot -AdbPath $adbPath -Device $device -SlotNum ([int]$t.slot)
        $cur = Read-ActivationRegion -Frame $f -X 155 -Y 740 -W 500 -H 115
        $ev = Evaluate-Target -Parsed $cur -Target $t
        $tag = if ($ev.IsHit) { "已达标" } elseif ($ev.IsSuspect -or $cur.IsWaiting) { "待复核" } else { "未达标" }
        $col = if ($ev.IsHit) { "Green" } else { "White" }
        Write-Log ("  槽位 {0} | 当前: {1} {2}+{3} (实际{4}, {5}%) | 目标: {6} {7}>={8} | [{9}]" -f `
            $t.slot, $cur.Hero, $cur.Attr, $cur.BaseVal, $cur.EffVal, $cur.Pct, $t.hero, $t.attr, $t.min_value, $tag) -Color $col
    }
    Write-Log "========== 只读检查完成 (未消耗任何资源) ==========" -Color Green
    exit 0
}

# 正式自动刷取流程
$totalRolls = 0
$summary = @()
$globalSw = [System.Diagnostics.Stopwatch]::StartNew()

foreach ($target in $activeTargets) {
    $slotNum = [int]$target.slot
    Write-Log "------------------------------------------------------------" -Color DarkCyan
    Write-Log ("开始处理槽位 {0}: 目标 = {1} {2} >= {3}" -f $slotNum, $target.hero, $target.attr, $target.min_value) -Color Cyan

    $frame = Select-ZhuzhanSlot -AdbPath $adbPath -Device $device -SlotNum $slotNum

    $medals = Read-MedalCount -Frame $frame

    # 检查底部已保存属性是否已经达标
    $curSaved = Read-ActivationRegion -Frame $frame -X 155 -Y 740 -W 500 -H 115 -ForceHighPrecision
    $curEval = Evaluate-Target -Parsed $curSaved -Target $target
    Write-Log ("槽位 {0} 当前已保存: {1} {2}+{3} (实际{4}, 加成{5}%) | 剩余勋章: {6}" -f `
        $slotNum, $curSaved.Hero, $curSaved.Attr, $curSaved.BaseVal, $curSaved.EffVal, $curSaved.Pct, $medals) -Color Gray

    if ($curEval.IsHit) {
        Write-Log "槽位 $slotNum 当前已达标，直接跳过！" -Color Green
        $summary += [PSCustomObject]@{ Slot = $slotNum; Status = "已达标(跳过)"; Result = "$($curSaved.Hero) $($curSaved.Attr)+$($curSaved.BaseVal)"; Rolls = 0 }
        continue
    }

    if (-not $curSaved.IsConsistent -or $curEval.IsSuspect) {
        throw "槽位 $slotNum 已保存属性待复核，暂停保护。"
    }
    if (-not (Test-RollBudget $medals $config.min_medals)) {
        throw "助战勋章余额不明或不足以支付 5 并保留 $($config.min_medals)，已停止。"
    }

    Invoke-VerifiedTap $frame $slotNum 'ResetActivateBtn'
    $popupReady = $false
    for ($w = 0; $w -lt 25; $w++) {
        Start-Sleep -Milliseconds 150
        $frame = Capture-Screen $adbPath $device
        if ([MtEngine]::IsPopupOpen($frame)) { $popupReady = $true; break }
    }
    if (-not $popupReady) { throw "未能打开槽位 $slotNum 的重置弹窗。" }
    Assert-ZhuzhanSlot $frame $slotNum $true
    $previous = Read-ActivationRegion $frame 85 405 550 100
    $preEval = Evaluate-Target $previous $target
    if ($preEval.IsHit -or $preEval.IsSuspect -or $previous.IsWaiting -eq [MtEngine]::IsSaveButtonEnabled($frame)) {
        throw "弹窗内已有待确认属性，请手动检查。$($previous.RawText)"
    }

    $slotRolls = 0
    $slotSw = [System.Diagnostics.Stopwatch]::StartNew()
    $slotDone = $false
    $abortAll = $false
    $settleMs = if ($null -ne $config.post_roll_settle_ms) { [int]$config.post_roll_settle_ms } else { 150 }
    $lastMedals = Read-MedalCount -Frame $frame
    if ($lastMedals -ne $medals) { throw "弹窗前后勋章读数不一致，暂停保护。" }

    while (-not $slotDone) {
        if ([int]$config.max_rolls_per_slot -gt 0 -and $slotRolls -ge [int]$config.max_rolls_per_slot) {
            Write-Log "槽位 $slotNum 已达到单槽位最大刷新次数 ($($config.max_rolls_per_slot))，跳过该槽位。" -Color Yellow
            $summary += [PSCustomObject]@{ Slot = $slotNum; Status = "达到次数上限"; Result = "-"; Rolls = $slotRolls }
            $frame = Close-PopupIfOpen $frame
            break
        }

        if (-not (Test-RollBudget $lastMedals $config.min_medals)) {
            Write-Log "已到勋章保留量，剩余 $lastMedals。" -Color Yellow
            $abortAll = $true
            break
        }
        Invoke-VerifiedTap $frame $slotNum 'PopupContinueBtn'

        # 对已提交的操作只等待，不补点。未能核对单次 5 勋章的扣费时暂停并保留现场。
        $updated = $false
        $waitSw = [System.Diagnostics.Stopwatch]::StartNew()
        while ($waitSw.ElapsedMilliseconds -lt [int]$config.roll_timeout_ms) {
            Start-Sleep -Milliseconds ([int]$config.poll_interval_ms)
            $curFrame = Capture-Screen $adbPath $device
            Assert-ZhuzhanSlot $curFrame $slotNum $true
            $balance = Read-MedalCount $curFrame
            if ($balance -lt 0 -or $balance -eq $lastMedals) { continue }
            if (($lastMedals - $balance) -ne 5) { throw "勋章扣减异常，请手动检查。" }
            if ($settleMs -gt 0) { Start-Sleep -Milliseconds $settleMs }
            $frame = Capture-Screen $adbPath $device
            Assert-ZhuzhanSlot $frame $slotNum $true
            if ((Read-MedalCount $frame) -eq $balance) {
                $lastMedals = $balance
                $updated = $true
                break
            }
        }
        if (-not $updated) { throw "未确认本次扣费，暂停保护。请手动检查游戏。" }
        $slotRolls++
        $totalRolls++

        $parsed = Read-ActivationRegion $frame 85 405 550 100
        if ($parsed.IsWaiting -or (Test-SameActivation $previous $parsed) -or -not [MtEngine]::IsSaveButtonEnabled($frame)) {
            Start-Sleep -Milliseconds 150
            $frame = Capture-Screen $adbPath $device
            Assert-ZhuzhanSlot $frame $slotNum $true
            $parsed = Read-ActivationRegion $frame 85 405 550 100 -ForceHighPrecision
            if ($parsed.IsWaiting -or (Test-SameActivation $previous $parsed) -or
                    -not [MtEngine]::IsSaveButtonEnabled($frame) -or (Read-MedalCount $frame) -ne $lastMedals) {
                throw "扣费后未确认新属性，请手动检查。"
            }
        }
        $previous = $parsed
        $eval = Evaluate-Target $parsed $target
        if ($eval.IsHit) {
            $fresh = Capture-Screen $adbPath $device
            Assert-ZhuzhanSlot $fresh $slotNum $true
            $recheck = Read-ActivationRegion $fresh 85 405 550 100 -ForceHighPrecision
            if (-not (Test-SameActivation $parsed $recheck) -or (Read-MedalCount $fresh) -ne $lastMedals) {
                $eval.IsHit = $false
                $eval.IsSuspect = $true
            }
        }

        if ($eval.IsHit) {
            Write-Log ("★★★ [槽位{0} 第{1}次] 命中目标!! {2} {3}+{4} (实际+{5}, 加成{6}%) ★★★" -f `
                $slotNum, $slotRolls, $parsed.Hero, $parsed.Attr, $parsed.BaseVal, $parsed.EffVal, $parsed.Pct) -Color Green

            if ($config.beep_on_hit) {
                try { [Console]::Beep(1000, 250); [Console]::Beep(1500, 400) } catch {}
            }
            if ($config.save_debug_on_hit) {
                $hitImg = Join-Path $script:LogDir ("hit_slot{0}_{1}_{2}_{3}.png" -f $slotNum, $parsed.BaseVal, (Get-Date -Format "yyyyMMdd_HHmmss"), $slotRolls)
                [MtEngine]::SaveRawAsPng($frame, $hitImg)
                Write-Log "已保存命中截图: $hitImg" -Color DarkGreen
            }

            Invoke-VerifiedTap $frame $slotNum 'PopupSaveBtn'
            Start-Sleep -Milliseconds 650

            # 不自动点击陌生确认框，只有确定保存成功、弹窗已恢复初始态才关闭。
            $afterSave = Capture-Screen $adbPath $device
            if ([MtEngine]::IsPopupOpen($afterSave) -and -not [MtEngine]::IsSaveButtonEnabled($afterSave) -and
                    (Read-ActivationRegion $afterSave 85 405 550 100).IsWaiting) {
                Assert-ZhuzhanSlot $afterSave $slotNum $true
                $afterSave = Close-PopupIfOpen $afterSave
            }
            Assert-ZhuzhanSlot $afterSave $slotNum $false
            $verifySaved = Read-ActivationRegion -Frame $afterSave -X 155 -Y 740 -W 500 -H 115 -ForceHighPrecision
            $verifyEval = Evaluate-Target -Parsed $verifySaved -Target $target

            if ($verifyEval.IsHit -and $verifySaved.BaseVal -eq $parsed.BaseVal -and $verifySaved.Pct -eq $parsed.Pct) {
                Write-Log ("✔ 槽位 {0} 保存并复核成功! 底部已确认: {1} {2}+{3} (用时 {4:N1}s, 共 {5} 次)" -f `
                    $slotNum, $verifySaved.Hero, $verifySaved.Attr, $verifySaved.BaseVal, $slotSw.Elapsed.TotalSeconds, $slotRolls) -Color Green
                $summary += [PSCustomObject]@{ Slot = $slotNum; Status = "成功保存"; Result = "$($verifySaved.Hero) $($verifySaved.Attr)+$($verifySaved.BaseVal)"; Rolls = $slotRolls }
                $slotDone = $true
                break
            } else {
                $errImg = Join-Path $script:LogDir ("save_verify_fail_slot{0}_{1}.png" -f $slotNum, (Get-Date -Format "yyyyMMdd_HHmmss"))
                [MtEngine]::SaveRawAsPng($afterSave, $errImg)
                Write-Log "⚠ 警告：点击保存属性后，底部属性校验未匹配 ($($verifySaved.RawText))！已截图 $errImg 并安全暂停，请手动确认，切勿丢失极品属性！" -Color Red
                $summary += [PSCustomObject]@{ Slot = $slotNum; Status = "保存待手动确认"; Result = $parsed.RawText; Rolls = $slotRolls }
                $abortAll = $true
                break
            }
        }
        elseif ($eval.IsSuspect) {
            Write-Log "⚠ [槽位$slotNum 第$slotRolls次] 疑似命中目标但 OCR 存在歧义: $($parsed.RawText)" -Color Yellow
            if ($config.save_debug_on_suspect) {
                $susImg = Join-Path $script:LogDir ("suspect_slot{0}_{1}.png" -f $slotNum, (Get-Date -Format "yyyyMMdd_HHmmss"))
                [MtEngine]::SaveRawAsPng($frame, $susImg)
                Write-Log "已保存待复核截图: $susImg" -Color Yellow
            }
            Write-Log "已暂停，请在模拟器中检查。" -Color Yellow
            if ($config.beep_on_hit) {
                try { [Console]::Beep(800, 300); [Console]::Beep(800, 300) } catch {}
            }
            $summary += [PSCustomObject]@{ Slot = $slotNum; Status = "疑似命中(已暂停保护)"; Result = $parsed.RawText; Rolls = $slotRolls }
            $abortAll = $true
            break
        }
        else {
            # 将每一次识别结果都记录到日志文件（方便事后 100% 审计），控制台按节奏输出避免刷屏
            $tsLog = Get-Date -Format "HH:mm:ss"
            Add-Content -Path $script:LogFile -Value ("[$tsLog]   [槽位{0} #{1}] {2} {3}+{4} (实际+{5}, 勋章:{6})" -f $slotNum, $slotRolls, $parsed.Hero, $parsed.Attr, $parsed.BaseVal, $parsed.EffVal, $lastMedals) -Encoding UTF8
            if ($eval.HeroOk -and $eval.AttrOk) {
                Write-Log ("  [槽位{0} #{1}] 接近目标! {2} {3}+{4} (目标>={5})" -f $slotNum, $slotRolls, $parsed.Hero, $parsed.Attr, $parsed.BaseVal, $target.min_value) -Color Yellow -NoFile
            } elseif ($eval.HeroOk) {
                Write-Log ("  [槽位{0} #{1}] 命中英雄: {2} {3}+{4}" -f $slotNum, $slotRolls, $parsed.Hero, $parsed.Attr, $parsed.BaseVal) -Color Cyan -NoFile
            } elseif ($slotRolls % 10 -eq 0 -or $slotRolls -le 5) {
                $rate = if ($slotSw.Elapsed.TotalSeconds -gt 0.5) { $slotRolls / $slotSw.Elapsed.TotalSeconds } else { 0 }
                Write-Log ("  [槽位{0} #{1}] {2} {3}+{4} ({5:N1}次/秒, 勋章:{6})" -f $slotNum, $slotRolls, $parsed.Hero, $parsed.Attr, $parsed.BaseVal, $rate, $lastMedals) -Color DarkGray -NoFile
            }
        }

    }

    if ($abortAll) { break }
}

$globalSw.Stop()
Write-Log "============================================================" -Color Cyan
Write-Log ("运行结束 | 总耗时: {0:hh\:mm\:ss} | 总刷新次数: {1}" -f $globalSw.Elapsed, $totalRolls) -Color Cyan
foreach ($s in $summary) {
    Write-Log ("  槽位 {0} | {1,-14} | {2} | 刷新 {3} 次" -f $s.Slot, $s.Status, $s.Result, $s.Rolls) -Color White
}
Write-Log "日志文件: $script:LogFile" -Color DarkGray
Write-Log "============================================================" -Color Cyan
