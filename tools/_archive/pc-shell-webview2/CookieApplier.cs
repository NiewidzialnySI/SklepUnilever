using Microsoft.Web.WebView2.Core;

namespace SklepUnileverPc;

/// <summary>F4: ustawia HttpOnly cookies Magento w WebView2 (jak chrome.cookies w rozszerzeniu).</summary>
internal static class CookieApplier
{
    public static IReadOnlyList<(string Name, string Value)> ParseCookieHeader(string header)
    {
        var list = new List<(string, string)>();
        if (string.IsNullOrWhiteSpace(header)) return list;

        foreach (var part in header.Split(';', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
        {
            var i = part.IndexOf('=');
            if (i <= 0) continue;
            var name = part[..i].Trim();
            var value = part[(i + 1)..].Trim();
            if (name.Length == 0) continue;
            list.Add((name, value));
        }
        return list;
    }

    public static async Task ApplyAsync(CoreWebView2 webView, string cookieHeader)
    {
        var parts = ParseCookieHeader(cookieHeader);
        if (parts.Count == 0)
            throw new InvalidOperationException("Pusty cookie header");

        var cm = webView.CookieManager;
        var applied = 0;
        foreach (var (name, value) in parts)
        {
            try
            {
                var cookie = cm.CreateCookie(name, value, AppConfig.ShopHost, "/");
                cookie.IsHttpOnly = true;
                cookie.IsSecure = true;
                // Sesja Magento — bez sztywnego Expires (session cookie)
                cm.AddOrUpdateCookie(cookie);
                applied++;
            }
            catch
            {
                // Nie logujemy wartości; pomijamy uszkodzone wpisy.
            }
        }

        if (applied == 0)
            throw new InvalidOperationException("Nie udało się ustawić żadnego cookie");

        await Task.CompletedTask.ConfigureAwait(false);
    }
}
