namespace SklepUnileverPc;

internal static class AppConfig
{
    public const string Alfabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    public const int KodLen = 8;
    public const int SessionIdLen = 22;
    public const int Pbkdf2Iter = 131072;
    public const long TtlMs = 5L * 60L * 1000L;

    public const string ShopUrl = "https://sklepfirmowyunilever.pl/";
    public const string ShopHost = "sklepfirmowyunilever.pl";

    public const string PcLoginBase = "https://sklepunilever-app.web.app/";
    public const string FirebaseApiKey = "AIzaSyDh3LsPO5qiGPbkxRuXRe43TcZzgBqVUK8";
    public const string DatabaseUrl =
        "https://sklepunilever-app-default-rtdb.europe-west1.firebasedatabase.app";
}
