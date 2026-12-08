using System.Drawing;
using System.Text.Json;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;
using QRCoder;

namespace SklepUnileverPc;

internal sealed class MainForm : Form
{
    private readonly FirebaseClient _firebase = new();
    private readonly WebView2 _web = new() { Dock = DockStyle.Fill };
    private readonly Label _status = new();
    private readonly Label _pin = new();
    private readonly Label _pinHint = new();
    private readonly PictureBox _qr = new();
    private readonly Button _btnNew = new();
    private readonly Panel _side = new();

    private string _sessionId = "";
    private byte[]? _rawKey;
    private string _pinKod = "";
    private bool _starting;
    private bool _applyStarted;
    private string? _lastPayloadEnc;

    public MainForm()
    {
        Text = "Sklep Unilever PC";
        Width = 1280;
        Height = 800;
        MinimumSize = new Size(960, 640);
        BackColor = Color.FromArgb(7, 11, 18);
        ForeColor = Color.FromArgb(242, 246, 251);
        Font = new Font("Segoe UI", 10f);

        BuildSide();
        var split = new SplitContainer
        {
            Dock = DockStyle.Fill,
            Orientation = Orientation.Vertical,
            SplitterDistance = 340,
            BackColor = Color.FromArgb(18, 26, 38)
        };
        split.Panel1.Controls.Add(_side);
        split.Panel2.Controls.Add(_web);
        Controls.Add(split);

        Shown += async (_, _) => await BootAsync();
        FormClosed += (_, _) =>
        {
            _firebase.StopPolling();
            _firebase.Dispose();
            if (_rawKey != null) Array.Clear(_rawKey);
        };
    }

    private void BuildSide()
    {
        _side.Dock = DockStyle.Fill;
        _side.Padding = new Padding(18);
        _side.BackColor = Color.FromArgb(18, 26, 38);

        var brand = new Label
        {
            Text = "SKLEP UNILEVER",
            AutoSize = true,
            ForeColor = Color.FromArgb(143, 163, 187),
            Font = new Font("Segoe UI", 8.5f, FontStyle.Bold),
            Location = new Point(18, 16)
        };
        var title = new Label
        {
            Text = "Logowanie PC",
            AutoSize = true,
            Font = new Font("Segoe UI", 16f, FontStyle.Bold),
            Location = new Point(18, 40)
        };
        var how = new Label
        {
            Text = "Na telefonie: PC → skanuj QR albo wpisz kod.\nSesja Magento wstawi się automatycznie w tym oknie.",
            AutoSize = false,
            Width = 300,
            Height = 56,
            ForeColor = Color.FromArgb(143, 163, 187),
            Location = new Point(18, 78)
        };

        _qr.Location = new Point(50, 150);
        _qr.Size = new Size(220, 220);
        _qr.SizeMode = PictureBoxSizeMode.Zoom;
        _qr.BackColor = Color.White;

        _pin.Text = "————————";
        _pin.Font = new Font("Consolas", 22f, FontStyle.Bold);
        _pin.ForeColor = Color.FromArgb(78, 195, 255);
        _pin.AutoSize = true;
        _pin.Location = new Point(48, 390);
        _pin.Cursor = Cursors.Hand;
        _pin.Click += (_, _) =>
        {
            if (_pinKod.Length == AppConfig.KodLen)
            {
                Clipboard.SetText(_pinKod);
                _pinHint.Text = "Skopiowano";
            }
        };

        _pinHint.Text = "Wpisz w apce albo skanuj QR";
        _pinHint.ForeColor = Color.FromArgb(143, 163, 187);
        _pinHint.AutoSize = true;
        _pinHint.Location = new Point(48, 430);

        _status.Text = "Start…";
        _status.AutoSize = false;
        _status.Width = 300;
        _status.Height = 60;
        _status.Location = new Point(18, 470);
        _status.ForeColor = Color.FromArgb(242, 246, 251);

        _btnNew.Text = "Nowy kod";
        _btnNew.Location = new Point(18, 545);
        _btnNew.Width = 300;
        _btnNew.Height = 40;
        _btnNew.FlatStyle = FlatStyle.Flat;
        _btnNew.BackColor = Color.FromArgb(30, 42, 58);
        _btnNew.ForeColor = Color.White;
        _btnNew.Click += async (_, _) => await StartSesjiAsync();

        _side.Controls.Add(brand);
        _side.Controls.Add(title);
        _side.Controls.Add(how);
        _side.Controls.Add(_qr);
        _side.Controls.Add(_pin);
        _side.Controls.Add(_pinHint);
        _side.Controls.Add(_status);
        _side.Controls.Add(_btnNew);
    }

    private void SetStatus(string text, bool warn = false)
    {
        void Apply()
        {
            _status.Text = text;
            _status.ForeColor = warn
                ? Color.FromArgb(255, 180, 92)
                : Color.FromArgb(242, 246, 251);
        }
        if (InvokeRequired) BeginInvoke(Apply);
        else Apply();
    }

    private async Task BootAsync()
    {
        try
        {
            SetStatus("Inicjalizacja WebView2…");
            var userData = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "SklepUnileverPc",
                "WebView2");
            Directory.CreateDirectory(userData);
            var env = await CoreWebView2Environment.CreateAsync(userDataFolder: userData);
            await _web.EnsureCoreWebView2Async(env);

            SetStatus("Logowanie Firebase…");
            await _firebase.SignInAnonymouslyAsync();
            await StartSesjiAsync();
        }
        catch (Exception ex)
        {
            SetStatus("Błąd startu: " + ex.Message, warn: true);
        }
    }

    private async Task StartSesjiAsync()
    {
        if (_starting) return;
        _starting = true;
        _applyStarted = false;
        _lastPayloadEnc = null;
        try
        {
            _firebase.StopPolling();
            SetStatus("Nowy kod…");

            _sessionId = CryptoPc.LosowyId(AppConfig.SessionIdLen);
            _rawKey = CryptoPc.GenerujKlucz();
            _pinKod = CryptoPc.LosowyId(AppConfig.KodLen);
            _pin.Text = _pinKod;
            _pinHint.Text = "Wpisz w apce albo skanuj QR";
            RysujQr();

            var teraz = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
            var expiresAt = teraz + AppConfig.TtlMs;
            var pcUid = _firebase.Uid ?? throw new InvalidOperationException("Brak UID");

            await _firebase.PutAsync($"pc_sessions/{_sessionId}", new
            {
                v = 2,
                status = "waiting_pc",
                pcUid,
                createdAt = teraz,
                expiresAt,
                pairCode = _pinKod,
                mirror = new
                {
                    etap = "WAITING",
                    status = "Czekam na telefon…",
                    oczekujeSms = false
                }
            });

            var (salt, wrap) = CryptoPc.ZawinKluczKodem(_pinKod, _sessionId, _rawKey);
            await _firebase.PutAsync($"pc_pair_codes/{_pinKod}", new
            {
                sessionId = _sessionId,
                salt,
                wrap,
                expiresAt,
                pcUid
            });

            SetStatus("Czekam na telefon…");
            _firebase.StartPolling(
                $"pc_sessions/{_sessionId}",
                TimeSpan.FromSeconds(1.2),
                OnSessionSnapshot,
                ex => SetStatus("Polling: " + ex.Message, warn: true));
        }
        catch (Exception ex)
        {
            SetStatus("Błąd sesji: " + ex.Message, warn: true);
        }
        finally
        {
            _starting = false;
        }
    }

    private void RysujQr()
    {
        var url =
            $"{AppConfig.PcLoginBase.TrimEnd('/')}/?s={Uri.EscapeDataString(_sessionId)}&v=2#k={CryptoPc.B64UrlEncode(_rawKey!)}";
        using var gen = new QRCodeGenerator();
        using var data = gen.CreateQrCode(url, QRCodeGenerator.ECCLevel.M);
        using var qr = new QRCode(data);
        using var bmp = qr.GetGraphic(6);
        _qr.Image?.Dispose();
        _qr.Image = new Bitmap(bmp);
    }

    private void OnSessionSnapshot(JsonElement? snap)
    {
        if (snap is null || snap.Value.ValueKind != JsonValueKind.Object)
        {
            SetStatus("Czekam na telefon…");
            return;
        }

        var d = snap.Value;
        var st = d.TryGetProperty("status", out var stEl) ? stEl.GetString() ?? "" : "";
        var mirrorStatus = "";
        if (d.TryGetProperty("mirror", out var mirror) && mirror.ValueKind == JsonValueKind.Object &&
            mirror.TryGetProperty("status", out var ms))
            mirrorStatus = ms.GetString() ?? "";

        if (st == "ready" &&
            d.TryGetProperty("payload", out var payload) &&
            payload.ValueKind == JsonValueKind.Object &&
            payload.TryGetProperty("enc", out var encEl))
        {
            var enc = encEl.GetString();
            if (string.IsNullOrEmpty(enc) || enc == _lastPayloadEnc) return;

            long expiresAt = 0;
            if (d.TryGetProperty("expiresAt", out var expEl) && expEl.TryGetInt64(out var exp))
                expiresAt = exp;
            if (expiresAt > 0 && expiresAt <= DateTimeOffset.UtcNow.ToUnixTimeMilliseconds())
            {
                SetStatus("Sesja PC wygasła. Utwórz nową.", warn: true);
                return;
            }

            _lastPayloadEnc = enc;
            var aad = payload.TryGetProperty("aad", out var aadEl)
                ? aadEl.GetString() ?? _sessionId
                : _sessionId;

            _ = ApplyPayloadAsync(enc, aad);
            return;
        }

        if (st is "claimed" or "logging_in")
        {
            SetStatus(string.IsNullOrEmpty(mirrorStatus) ? "Telefon połączony…" : mirrorStatus);
            return;
        }

        if (st == "consumed")
        {
            SetStatus("Zalogowano — sklep w oknie po prawej.");
            return;
        }

        SetStatus(string.IsNullOrEmpty(mirrorStatus) ? "Czekam na telefon…" : mirrorStatus);
    }

    private async Task ApplyPayloadAsync(string enc, string aad)
    {
        if (_applyStarted || _rawKey == null) return;
        _applyStarted = true;
        string? cookies = null;
        try
        {
            SetStatus("Odszyfrowuję…");
            var obj = CryptoPc.DecryptPayload(_rawKey, enc, aad);
            if (obj.TryGetProperty("cookies", out var cEl))
                cookies = cEl.GetString();

            if (string.IsNullOrWhiteSpace(cookies))
            {
                SetStatus("Brak cookies w payloadzie", warn: true);
                _applyStarted = false;
                return;
            }

            SetStatus("Ustawiam sesję Magento…");
            if (_web.CoreWebView2 == null)
                throw new InvalidOperationException("WebView2 niegotowy");

            await CookieApplier.ApplyAsync(_web.CoreWebView2, cookies);
            cookies = null;

            await _firebase.PatchAsync($"pc_sessions/{_sessionId}", new
            {
                status = "consumed",
                payload = (object?)null
            });

            SetStatus("Otwieram sklep…");
            _web.CoreWebView2.Navigate(AppConfig.ShopUrl);
            SetStatus("Zalogowano — sklep w oknie po prawej.");
        }
        catch (Exception ex)
        {
            SetStatus("Apply: " + ex.Message, warn: true);
            _applyStarted = false;
        }
        finally
        {
            // Nie trzymaj plaintext cookies
            cookies = null;
        }
    }
}
