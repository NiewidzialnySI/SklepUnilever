using System.Text;
using System.Text.Json;

namespace SklepUnileverPc;

/// <summary>Firebase Auth anonymous + RTDB REST (bez SDK Google).</summary>
internal sealed class FirebaseClient : IDisposable
{
    private readonly HttpClient _http = new() { Timeout = TimeSpan.FromSeconds(30) };
    private string? _idToken;
    private string? _uid;
    private CancellationTokenSource? _listenCts;

    public string? Uid => _uid;
    public bool IsSignedIn => !string.IsNullOrEmpty(_idToken) && !string.IsNullOrEmpty(_uid);

    public async Task SignInAnonymouslyAsync(CancellationToken ct = default)
    {
        var url =
            $"https://identitytoolkit.googleapis.com/v1/accounts:signUp?key={AppConfig.FirebaseApiKey}";
        using var content = new StringContent(
            "{\"returnSecureToken\":true}",
            Encoding.UTF8,
            "application/json");
        using var resp = await _http.PostAsync(url, content, ct).ConfigureAwait(false);
        var body = await resp.Content.ReadAsStringAsync(ct).ConfigureAwait(false);
        if (!resp.IsSuccessStatusCode)
            throw new InvalidOperationException("Firebase Auth: " + Trunc(body));

        using var doc = JsonDocument.Parse(body);
        _idToken = doc.RootElement.GetProperty("idToken").GetString()
            ?? throw new InvalidOperationException("Brak idToken");
        _uid = doc.RootElement.GetProperty("localId").GetString()
            ?? throw new InvalidOperationException("Brak localId");
    }

    public async Task PutAsync(string path, object value, CancellationToken ct = default)
    {
        EnsureAuth();
        var url = BuildUrl(path);
        var json = JsonSerializer.Serialize(value);
        using var req = new HttpRequestMessage(HttpMethod.Put, url)
        {
            Content = new StringContent(json, Encoding.UTF8, "application/json")
        };
        using var resp = await _http.SendAsync(req, ct).ConfigureAwait(false);
        var body = await resp.Content.ReadAsStringAsync(ct).ConfigureAwait(false);
        if (!resp.IsSuccessStatusCode)
            throw new InvalidOperationException("RTDB PUT " + path + ": " + Trunc(body));
    }

    public async Task PatchAsync(string path, object value, CancellationToken ct = default)
    {
        EnsureAuth();
        var url = BuildUrl(path);
        var json = JsonSerializer.Serialize(value);
        using var req = new HttpRequestMessage(HttpMethod.Patch, url)
        {
            Content = new StringContent(json, Encoding.UTF8, "application/json")
        };
        using var resp = await _http.SendAsync(req, ct).ConfigureAwait(false);
        var body = await resp.Content.ReadAsStringAsync(ct).ConfigureAwait(false);
        if (!resp.IsSuccessStatusCode)
            throw new InvalidOperationException("RTDB PATCH " + path + ": " + Trunc(body));
    }

    public async Task<JsonElement?> GetAsync(string path, CancellationToken ct = default)
    {
        EnsureAuth();
        var url = BuildUrl(path);
        using var resp = await _http.GetAsync(url, ct).ConfigureAwait(false);
        var body = await resp.Content.ReadAsStringAsync(ct).ConfigureAwait(false);
        if (!resp.IsSuccessStatusCode)
            throw new InvalidOperationException("RTDB GET " + path + ": " + Trunc(body));
        if (string.IsNullOrWhiteSpace(body) || body == "null")
            return null;
        using var doc = JsonDocument.Parse(body);
        return doc.RootElement.Clone();
    }

    /// <summary>Prosty long-poll: GET co intervalMs (wystarczy do sesji 5 min).</summary>
    public void StartPolling(
        string path,
        TimeSpan interval,
        Action<JsonElement?> onValue,
        Action<Exception>? onError = null)
    {
        StopPolling();
        _listenCts = new CancellationTokenSource();
        var ct = _listenCts.Token;
        _ = Task.Run(async () =>
        {
            string? lastRaw = null;
            while (!ct.IsCancellationRequested)
            {
                try
                {
                    EnsureAuth();
                    var url = BuildUrl(path);
                    using var resp = await _http.GetAsync(url, ct).ConfigureAwait(false);
                    var body = await resp.Content.ReadAsStringAsync(ct).ConfigureAwait(false);
                    if (!resp.IsSuccessStatusCode)
                        throw new InvalidOperationException("poll " + Trunc(body));

                    if (!string.Equals(body, lastRaw, StringComparison.Ordinal))
                    {
                        lastRaw = body;
                        if (string.IsNullOrWhiteSpace(body) || body == "null")
                            onValue(null);
                        else
                        {
                            using var doc = JsonDocument.Parse(body);
                            onValue(doc.RootElement.Clone());
                        }
                    }
                }
                catch (OperationCanceledException) when (ct.IsCancellationRequested)
                {
                    break;
                }
                catch (Exception ex)
                {
                    onError?.Invoke(ex);
                }

                try
                {
                    await Task.Delay(interval, ct).ConfigureAwait(false);
                }
                catch (OperationCanceledException)
                {
                    break;
                }
            }
        }, ct);
    }

    public void StopPolling()
    {
        try { _listenCts?.Cancel(); } catch { /* ignore */ }
        _listenCts?.Dispose();
        _listenCts = null;
    }

    public void Dispose()
    {
        StopPolling();
        _http.Dispose();
    }

    private void EnsureAuth()
    {
        if (string.IsNullOrEmpty(_idToken))
            throw new InvalidOperationException("Najpierw SignInAnonymously");
    }

    private string BuildUrl(string path)
    {
        var p = path.Trim().Trim('/');
        return $"{AppConfig.DatabaseUrl.TrimEnd('/')}/{p}.json?auth={Uri.EscapeDataString(_idToken!)}";
    }

    private static string Trunc(string s) =>
        s.Length <= 240 ? s : s[..240] + "…";
}
