using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Security.Cryptography;
using System.Text;
using System.Threading.Tasks;
using System.Web.Script.Serialization;
using System.Windows.Forms;

namespace EeaaoDesktop
{
    internal static class Theme
    {
        public static readonly Color Canvas = Color.FromArgb(246, 246, 243);      // #f6f6f3
        public static readonly Color Surface = Color.FromArgb(255, 255, 255);     // #ffffff
        public static readonly Color Subtle = Color.FromArgb(243, 243, 239);      // #f3f3ef
        public static readonly Color Border = Color.FromArgb(230, 228, 222);      // #e6e4de
        public static readonly Color TextPrimary = Color.FromArgb(37, 41, 50);    // #252932
        public static readonly Color TextMuted = Color.FromArgb(111, 118, 131);   // #6f7683
        public static readonly Color Accent = Color.FromArgb(91, 118, 163);       // #5b76a3
        public static readonly Color AccentSoft = Color.FromArgb(236, 240, 247);  // #ecf0f7
        public static readonly Color Ok = Color.FromArgb(46, 125, 84);            // #2e7d54
        public static readonly Color Err = Color.FromArgb(173, 63, 79);           // #ad3f4f
    }

    internal sealed class SessionData
    {
        public string ServerUrl { get; set; }
        public string AccessToken { get; set; }
        public string Username { get; set; }
        public string DisplayName { get; set; }
        public string Email { get; set; }
        public string Role { get; set; }
        public string SessionId { get; set; }
        public string[] Scopes { get; set; }
    }

    internal static class SessionStore
    {
        private static readonly string StorePath = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "EEAAO",
            "desktop_session.dat"
        );
        private static readonly JavaScriptSerializer Json = new JavaScriptSerializer();

        public static void Save(SessionData data)
        {
            var dir = Path.GetDirectoryName(StorePath);
            if (!Directory.Exists(dir)) Directory.CreateDirectory(dir);
            var raw = Encoding.UTF8.GetBytes(Json.Serialize(data));
            var encrypted = ProtectedData.Protect(raw, null, DataProtectionScope.CurrentUser);
            File.WriteAllBytes(StorePath, encrypted);
        }

        public static SessionData Load()
        {
            try
            {
                if (!File.Exists(StorePath)) return null;
                var encrypted = File.ReadAllBytes(StorePath);
                var raw = ProtectedData.Unprotect(encrypted, null, DataProtectionScope.CurrentUser);
                var data = Json.Deserialize<SessionData>(Encoding.UTF8.GetString(raw));
                if (data == null || string.IsNullOrWhiteSpace(data.AccessToken)) return null;
                return data;
            }
            catch
            {
                return null;
            }
        }

        public static void Clear()
        {
            try
            {
                if (File.Exists(StorePath)) File.Delete(StorePath);
            }
            catch { }
        }
    }

    internal sealed class ApiClient
    {
        // EEAAO_TUNNEL_URL_PLACEHOLDER
        public const string DefaultServerUrl = "https://eeaao.domain-anda.com";

        private readonly HttpClient _http;
        private readonly JavaScriptSerializer _json = new JavaScriptSerializer();

        public ApiClient()
        {
            _http = new HttpClient { Timeout = TimeSpan.FromSeconds(15) };
        }

        public async Task<Dictionary<string, object>> GetRegistrationStatusAsync(string serverUrl)
        {
            var url = Normalize(serverUrl) + "/api/v1/auth/registration-status";
            var resp = await _http.GetAsync(url);
            return await ParseAsync(resp);
        }

        public async Task<SessionData> LoginAsync(string serverUrl, string username, string password)
        {
            var baseUrl = Normalize(serverUrl);
            var payload = _json.Serialize(new { username = username.Trim(), password });
            var content = new StringContent(payload, Encoding.UTF8, "application/json");
            var resp = await _http.PostAsync(baseUrl + "/api/v1/auth/login", content);
            var map = await ParseAsync(resp);
            return ToSession(baseUrl, map);
        }

        public async Task<SessionData> RegisterAsync(
            string serverUrl,
            string displayName,
            string username,
            string email,
            string password,
            string confirmPassword,
            string inviteCode)
        {
            var baseUrl = Normalize(serverUrl);
            var payload = _json.Serialize(new
            {
                display_name = displayName.Trim(),
                username = username.Trim(),
                email = email.Trim(),
                password,
                confirm_password = confirmPassword,
                invite_code = inviteCode.Trim()
            });
            var content = new StringContent(payload, Encoding.UTF8, "application/json");
            var resp = await _http.PostAsync(baseUrl + "/api/v1/auth/register", content);
            var map = await ParseAsync(resp);
            return ToSession(baseUrl, map);
        }

        public async Task<Dictionary<string, object>> GetMeAsync(SessionData session)
        {
            var req = new HttpRequestMessage(HttpMethod.Get, Normalize(session.ServerUrl) + "/api/v1/auth/me");
            req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", session.AccessToken);
            var resp = await _http.SendAsync(req);
            return await ParseAsync(resp);
        }

        public async Task LogoutAsync(SessionData session)
        {
            try
            {
                var req = new HttpRequestMessage(HttpMethod.Post, Normalize(session.ServerUrl) + "/api/v1/auth/logout");
                req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", session.AccessToken);
                req.Content = new StringContent("{}", Encoding.UTF8, "application/json");
                await _http.SendAsync(req);
            }
            catch { }
        }

        public static string Normalize(string url)
        {
            var trimmed = (url ?? DefaultServerUrl).Trim().TrimEnd('/');
            if (trimmed.Length == 0) return DefaultServerUrl;
            if (trimmed.StartsWith("https://", StringComparison.OrdinalIgnoreCase) ||
                trimmed.StartsWith("http://", StringComparison.OrdinalIgnoreCase))
                return trimmed;
            return "https://" + trimmed;
        }

        public static bool IsLoopbackHttp(string url)
        {
            var lower = (url ?? "").ToLowerInvariant();
            return lower.StartsWith("http://127.0.0.1") ||
                   lower.StartsWith("http://localhost");
        }

        private async Task<Dictionary<string, object>> ParseAsync(HttpResponseMessage resp)
        {
            var body = await resp.Content.ReadAsStringAsync();
            Dictionary<string, object> parsed = null;
            try
            {
                parsed = _json.Deserialize<Dictionary<string, object>>(body);
            }
            catch { }

            if (!resp.IsSuccessStatusCode)
            {
                string msg = "HTTP " + (int)resp.StatusCode;
                if (parsed != null && parsed.ContainsKey("error"))
                {
                    var errObj = parsed["error"] as Dictionary<string, object>;
                    if (errObj != null && errObj.ContainsKey("message") && errObj["message"] != null)
                        msg = errObj["message"].ToString();
                }
                throw new InvalidOperationException(msg);
            }
            return parsed ?? new Dictionary<string, object>();
        }

        private static SessionData ToSession(string baseUrl, Dictionary<string, object> map)
        {
            var scopes = new List<string>();
            if (map.ContainsKey("scopes"))
            {
                var arr = map["scopes"] as System.Collections.ArrayList;
                if (arr != null)
                {
                    foreach (var item in arr)
                        if (item != null) scopes.Add(item.ToString());
                }
            }
            return new SessionData
            {
                ServerUrl = baseUrl,
                AccessToken = GetStr(map, "access_token"),
                Username = GetStr(map, "subject"),
                DisplayName = GetStr(map, "display_name"),
                Email = GetStr(map, "email"),
                Role = GetStr(map, "role", "user"),
                SessionId = GetStr(map, "session_id"),
                Scopes = scopes.ToArray()
            };
        }

        public static string GetStr(Dictionary<string, object> map, string key, string fallback = "")
        {
            if (map != null && map.ContainsKey(key) && map[key] != null)
                return map[key].ToString();
            return fallback;
        }
    }

    internal sealed class MainForm : Form
    {
        private readonly ApiClient _api = new ApiClient();
        private SessionData _session;
        private bool _registerMode;
        private bool _regEnabled = true;
        private bool _inviteRequired;

        private readonly Panel _card = new Panel();
        private readonly TextBox _serverBox = new TextBox();
        private readonly Button _checkBtn = new Button();
        private readonly Button _tabLoginBtn = new Button();
        private readonly Button _tabRegBtn = new Button();

        private readonly Panel _authPanel = new Panel();
        private readonly Label _lblDisplayName = new Label();
        private readonly TextBox _displayNameBox = new TextBox();
        private readonly TextBox _userBox = new TextBox();
        private readonly Label _lblEmail = new Label();
        private readonly TextBox _emailBox = new TextBox();
        private readonly TextBox _passBox = new TextBox();
        private readonly Label _lblConfirm = new Label();
        private readonly TextBox _confirmBox = new TextBox();
        private readonly Label _lblInvite = new Label();
        private readonly TextBox _inviteBox = new TextBox();
        private readonly CheckBox _showPwCheck = new CheckBox();
        private readonly Button _submitBtn = new Button();
        private readonly Label _statusLabel = new Label();

        private readonly Panel _signedInPanel = new Panel();
        private readonly Label _profileName = new Label();
        private readonly Label _profileMeta = new Label();
        private readonly Label _profileScopes = new Label();
        private readonly Button _openWebBtn = new Button();
        private readonly Button _refreshMeBtn = new Button();
        private readonly Button _logoutBtn = new Button();

        public MainForm()
        {
            Text = "EEAAO — Desktop Client";
            Size = new Size(490, 650);
            MinimumSize = new Size(450, 580);
            StartPosition = FormStartPosition.CenterScreen;
            BackColor = Theme.Canvas;
            Font = new Font("Segoe UI", 9.5f);
            FormBorderStyle = FormBorderStyle.FixedSingle;
            MaximizeBox = false;

            BuildUi();
            _session = SessionStore.Load();
            if (_session != null)
            {
                _serverBox.Text = _session.ServerUrl;
                ShowSignedIn(_session);
                var t1 = RefreshProfileAsync();
            }
            else
            {
                ShowAuth(false);
                var t2 = CheckServerStatusAsync();
            }
        }

        private void BuildUi()
        {
            _card.BackColor = Theme.Surface;
            _card.Location = new Point(26, 20);
            _card.Size = new Size(422, 572);
            _card.Paint += (s, e) =>
            {
                using (var pen = new Pen(Theme.Border, 1))
                    e.Graphics.DrawRectangle(pen, 0, 0, _card.Width - 1, _card.Height - 1);
            };
            Controls.Add(_card);

            var mark = new Label
            {
                Text = "E",
                BackColor = Theme.AccentSoft,
                ForeColor = Theme.Accent,
                Font = new Font("Segoe UI", 12f, FontStyle.Bold),
                TextAlign = ContentAlignment.MiddleCenter,
                Location = new Point(24, 22),
                Size = new Size(34, 34)
            };
            _card.Controls.Add(mark);

            _card.Controls.Add(new Label
            {
                Text = "EEAAO Desktop",
                ForeColor = Theme.TextPrimary,
                Font = new Font("Segoe UI", 14f, FontStyle.Bold),
                Location = new Point(66, 18),
                Size = new Size(280, 26)
            });
            _card.Controls.Add(new Label
            {
                Text = "Windows Client · Sesi terenkripsi DPAPI",
                ForeColor = Theme.TextMuted,
                Font = new Font("Segoe UI", 8.5f),
                Location = new Point(67, 42),
                Size = new Size(310, 18)
            });

            _card.Controls.Add(MakeLabel("Server URL (Static HTTPS Cloudflare Tunnel)", 24, 72));
            _serverBox.Text = ApiClient.DefaultServerUrl;
            _serverBox.Location = new Point(24, 92);
            _serverBox.Size = new Size(292, 26);
            _card.Controls.Add(_serverBox);

            _checkBtn.Text = "Cek";
            _checkBtn.Location = new Point(322, 91);
            _checkBtn.Size = new Size(76, 26);
            StyleSecondaryButton(_checkBtn);
            _checkBtn.Click += async (s, e) => await CheckServerStatusAsync();
            _card.Controls.Add(_checkBtn);

            // Segmented Auth tabs
            _tabLoginBtn.Text = "Masuk";
            _tabLoginBtn.Location = new Point(24, 128);
            _tabLoginBtn.Size = new Size(185, 32);
            _tabLoginBtn.Click += (s, e) => ShowAuth(false);
            _card.Controls.Add(_tabLoginBtn);

            _tabRegBtn.Text = "Daftar Akun";
            _tabRegBtn.Location = new Point(213, 128);
            _tabRegBtn.Size = new Size(185, 32);
            _tabRegBtn.Click += (s, e) => { if (_regEnabled) ShowAuth(true); };
            _card.Controls.Add(_tabRegBtn);

            // Auth Panel
            _authPanel.Location = new Point(24, 170);
            _authPanel.Size = new Size(374, 382);
            _card.Controls.Add(_authPanel);

            int y = 0;
            _lblDisplayName.Text = "Nama Lengkap (opsional)";
            _lblDisplayName.ForeColor = Theme.TextMuted;
            _lblDisplayName.Font = new Font("Segoe UI", 8.5f);
            _lblDisplayName.Location = new Point(0, y);
            _lblDisplayName.Size = new Size(370, 18);
            _authPanel.Controls.Add(_lblDisplayName);
            _displayNameBox.Location = new Point(0, y + 18);
            _displayNameBox.Size = new Size(370, 26);
            _authPanel.Controls.Add(_displayNameBox);

            _authPanel.Controls.Add(MakeLabel("Username", 0, y + 50));
            _userBox.Location = new Point(0, y + 68);
            _userBox.Size = new Size(370, 26);
            _authPanel.Controls.Add(_userBox);

            _lblEmail.Text = "Email (opsional)";
            _lblEmail.ForeColor = Theme.TextMuted;
            _lblEmail.Font = new Font("Segoe UI", 8.5f);
            _lblEmail.Location = new Point(0, y + 100);
            _lblEmail.Size = new Size(370, 18);
            _authPanel.Controls.Add(_lblEmail);
            _emailBox.Location = new Point(0, y + 118);
            _emailBox.Size = new Size(370, 26);
            _authPanel.Controls.Add(_emailBox);

            _authPanel.Controls.Add(MakeLabel("Password", 0, y + 150));
            _passBox.Location = new Point(0, y + 168);
            _passBox.Size = new Size(370, 26);
            _passBox.UseSystemPasswordChar = true;
            _authPanel.Controls.Add(_passBox);

            _lblConfirm.Text = "Konfirmasi Password";
            _lblConfirm.ForeColor = Theme.TextMuted;
            _lblConfirm.Font = new Font("Segoe UI", 8.5f);
            _lblConfirm.Location = new Point(0, y + 200);
            _lblConfirm.Size = new Size(370, 18);
            _authPanel.Controls.Add(_lblConfirm);
            _confirmBox.Location = new Point(0, y + 218);
            _confirmBox.Size = new Size(370, 26);
            _confirmBox.UseSystemPasswordChar = true;
            _authPanel.Controls.Add(_confirmBox);

            _lblInvite.Text = "Kode Undangan Server";
            _lblInvite.ForeColor = Theme.TextMuted;
            _lblInvite.Font = new Font("Segoe UI", 8.5f);
            _lblInvite.Location = new Point(0, y + 250);
            _lblInvite.Size = new Size(370, 18);
            _authPanel.Controls.Add(_lblInvite);
            _inviteBox.Location = new Point(0, y + 268);
            _inviteBox.Size = new Size(370, 26);
            _authPanel.Controls.Add(_inviteBox);

            _showPwCheck.Text = "Tampilkan password";
            _showPwCheck.ForeColor = Theme.TextMuted;
            _showPwCheck.Font = new Font("Segoe UI", 8.5f);
            _showPwCheck.Location = new Point(0, y + 298);
            _showPwCheck.Size = new Size(200, 20);
            _showPwCheck.CheckedChanged += (s, e) =>
            {
                _passBox.UseSystemPasswordChar = !_showPwCheck.Checked;
                _confirmBox.UseSystemPasswordChar = !_showPwCheck.Checked;
            };
            _authPanel.Controls.Add(_showPwCheck);

            _submitBtn.Text = "Masuk ke EEAAO";
            _submitBtn.Location = new Point(0, y + 324);
            _submitBtn.Size = new Size(370, 36);
            _submitBtn.BackColor = Theme.Accent;
            _submitBtn.ForeColor = Color.White;
            _submitBtn.FlatStyle = FlatStyle.Flat;
            _submitBtn.FlatAppearance.BorderSize = 0;
            _submitBtn.Font = new Font("Segoe UI", 9.5f, FontStyle.Bold);
            _submitBtn.Click += async (s, e) => await SubmitAuthAsync();
            _authPanel.Controls.Add(_submitBtn);

            _statusLabel.Location = new Point(24, 536);
            _statusLabel.Size = new Size(374, 30);
            _statusLabel.ForeColor = Theme.TextMuted;
            _statusLabel.Font = new Font("Segoe UI", 8.5f);
            _card.Controls.Add(_statusLabel);

            // Signed-In Panel
            _signedInPanel.Location = new Point(24, 172);
            _signedInPanel.Size = new Size(374, 350);
            _signedInPanel.Visible = false;
            _card.Controls.Add(_signedInPanel);

            var profileBox = new Panel
            {
                BackColor = Theme.Subtle,
                Location = new Point(0, 0),
                Size = new Size(374, 134)
            };
            profileBox.Paint += (s, e) =>
            {
                using (var pen = new Pen(Theme.Border, 1))
                    e.Graphics.DrawRectangle(pen, 0, 0, profileBox.Width - 1, profileBox.Height - 1);
            };
            _signedInPanel.Controls.Add(profileBox);

            _profileName.Font = new Font("Segoe UI", 13f, FontStyle.Bold);
            _profileName.ForeColor = Theme.TextPrimary;
            _profileName.Location = new Point(16, 14);
            _profileName.Size = new Size(342, 26);
            profileBox.Controls.Add(_profileName);

            _profileMeta.Font = new Font("Segoe UI", 9f);
            _profileMeta.ForeColor = Theme.TextMuted;
            _profileMeta.Location = new Point(16, 44);
            _profileMeta.Size = new Size(342, 36);
            profileBox.Controls.Add(_profileMeta);

            _profileScopes.Font = new Font("Consolas", 8f);
            _profileScopes.ForeColor = Theme.Accent;
            _profileScopes.Location = new Point(16, 86);
            _profileScopes.Size = new Size(342, 36);
            profileBox.Controls.Add(_profileScopes);

            _openWebBtn.Text = "Buka Dashboard EEAAO (App Mode)";
            _openWebBtn.Location = new Point(0, 156);
            _openWebBtn.Size = new Size(374, 38);
            _openWebBtn.BackColor = Theme.Accent;
            _openWebBtn.ForeColor = Color.White;
            _openWebBtn.FlatStyle = FlatStyle.Flat;
            _openWebBtn.FlatAppearance.BorderSize = 0;
            _openWebBtn.Font = new Font("Segoe UI", 9.5f, FontStyle.Bold);
            _openWebBtn.Click += (s, e) => OpenDashboardWindow();
            _signedInPanel.Controls.Add(_openWebBtn);

            _refreshMeBtn.Text = "Refresh Profil";
            _refreshMeBtn.Location = new Point(0, 206);
            _refreshMeBtn.Size = new Size(182, 34);
            StyleSecondaryButton(_refreshMeBtn);
            _refreshMeBtn.Click += async (s, e) => await RefreshProfileAsync();
            _signedInPanel.Controls.Add(_refreshMeBtn);

            _logoutBtn.Text = "Keluar (Revoke Sesi)";
            _logoutBtn.Location = new Point(192, 206);
            _logoutBtn.Size = new Size(182, 34);
            _logoutBtn.BackColor = Color.FromArgb(252, 236, 239);
            _logoutBtn.ForeColor = Theme.Err;
            _logoutBtn.FlatStyle = FlatStyle.Flat;
            _logoutBtn.FlatAppearance.BorderSize = 0;
            _logoutBtn.Click += async (s, e) => await LogoutAsync();
            _signedInPanel.Controls.Add(_logoutBtn);

            _signedInPanel.Controls.Add(new Label
            {
                Text = "Token sesi Anda tersimpan terenkripsi memakai Windows DPAPI\n(%LOCALAPPDATA%\\EEAAO\\desktop_session.dat). Demi keamanan,\nJWT tidak dikirim lewat argumen URL saat membuka App Mode.",
                ForeColor = Theme.TextMuted,
                Font = new Font("Segoe UI", 8f),
                Location = new Point(0, 258),
                Size = new Size(374, 54)
            });

            AcceptButton = _submitBtn;
        }

        private static Label MakeLabel(string text, int x, int y)
        {
            return new Label
            {
                Text = text,
                ForeColor = Theme.TextMuted,
                Font = new Font("Segoe UI", 8.5f),
                Location = new Point(x, y),
                Size = new Size(370, 18)
            };
        }

        private static void StyleSecondaryButton(Button btn)
        {
            btn.BackColor = Theme.Subtle;
            btn.ForeColor = Theme.TextPrimary;
            btn.FlatStyle = FlatStyle.Flat;
            btn.FlatAppearance.BorderColor = Theme.Border;
            btn.FlatAppearance.BorderSize = 1;
        }

        private void ShowAuth(bool register)
        {
            _registerMode = register;
            _signedInPanel.Visible = false;
            _authPanel.Visible = true;
            _tabLoginBtn.Visible = true;
            _tabRegBtn.Visible = true;

            _tabLoginBtn.FlatStyle = FlatStyle.Flat;
            _tabRegBtn.FlatStyle = FlatStyle.Flat;
            _tabLoginBtn.BackColor = register ? Theme.Subtle : Theme.AccentSoft;
            _tabLoginBtn.ForeColor = register ? Theme.TextMuted : Theme.Accent;
            _tabLoginBtn.FlatAppearance.BorderColor = Theme.Border;
            _tabRegBtn.BackColor = register ? Theme.AccentSoft : Theme.Subtle;
            _tabRegBtn.ForeColor = register ? (_regEnabled ? Theme.Accent : Theme.TextMuted) : Theme.TextMuted;
            _tabRegBtn.FlatAppearance.BorderColor = Theme.Border;
            _tabRegBtn.Enabled = _regEnabled;
            _tabRegBtn.Text = _regEnabled ? "Daftar Akun" : "Daftar (Off)";

            _lblDisplayName.Visible = register;
            _displayNameBox.Visible = register;
            _lblEmail.Visible = register;
            _emailBox.Visible = register;
            _lblConfirm.Visible = register;
            _confirmBox.Visible = register;
            _lblInvite.Visible = register && _inviteRequired;
            _inviteBox.Visible = register && _inviteRequired;

            _submitBtn.Text = register ? "Daftar & Masuk" : "Masuk ke EEAAO";
            if (!register && string.IsNullOrWhiteSpace(_userBox.Text)) _userBox.Text = "admin";
        }

        private void ShowSignedIn(SessionData s)
        {
            _authPanel.Visible = false;
            _tabLoginBtn.Visible = false;
            _tabRegBtn.Visible = false;
            _signedInPanel.Visible = true;

            _profileName.Text = string.IsNullOrWhiteSpace(s.DisplayName) ? s.Username : s.DisplayName;
            var emailPart = string.IsNullOrWhiteSpace(s.Email) ? "" : " · " + s.Email;
            _profileMeta.Text = "@" + s.Username + " (" + s.Role + ")" + emailPart + "\nSesi: " + s.SessionId;
            _profileScopes.Text = "Scopes: " + string.Join(", ", s.Scopes ?? new string[0]);
            SetStatus("Terhubung sebagai " + s.Username + " (" + s.Role + ").", Theme.Ok);
        }

        private async Task CheckServerStatusAsync()
        {
            var normalized = ApiClient.Normalize(_serverBox.Text);
            _serverBox.Text = normalized;
            if (normalized.StartsWith("http://", StringComparison.OrdinalIgnoreCase) && !ApiClient.IsLoopbackHttp(normalized))
            {
                SetStatus("Peringatan: gunakan https:// untuk koneksi Cloudflare Tunnel publik.", Theme.Err);
                return;
            }
            SetStatus("Memeriksa status server...", Theme.TextMuted);
            try
            {
                var st = await _api.GetRegistrationStatusAsync(normalized);
                _regEnabled = st.ContainsKey("enabled") && Convert.ToBoolean(st["enabled"]);
                _inviteRequired = st.ContainsKey("invite_required") && Convert.ToBoolean(st["invite_required"]);
                var count = ApiClient.GetStr(st, "user_count", "0");
                if (!_regEnabled && _registerMode) _registerMode = false;
                if (_session == null) ShowAuth(_registerMode);
                SetStatus(
                    _regEnabled
                        ? "Server online · registrasi aktif" + (_inviteRequired ? " (butuh kode undangan)" : "") + " · " + count + " akun."
                        : "Server online · registrasi akun baru dinonaktifkan oleh admin.",
                    Theme.Ok
                );
            }
            catch (Exception ex)
            {
                SetStatus("Server belum terjangkau: " + ex.Message, Theme.Err);
            }
        }

        private async Task SubmitAuthAsync()
        {
            var url = _serverBox.Text.Trim();
            var user = _userBox.Text.Trim();
            var pw = _passBox.Text;

            if (string.IsNullOrWhiteSpace(url) || string.IsNullOrWhiteSpace(user) || string.IsNullOrWhiteSpace(pw))
            {
                SetStatus("Server URL, username, dan password wajib diisi.", Theme.Err);
                return;
            }
            if (_registerMode)
            {
                if (pw.Length < 8)
                {
                    SetStatus("Password minimal 8 karakter.", Theme.Err);
                    return;
                }
                if (pw != _confirmBox.Text)
                {
                    SetStatus("Konfirmasi password tidak cocok.", Theme.Err);
                    return;
                }
            }

            _submitBtn.Enabled = false;
            SetStatus(_registerMode ? "Mendaftarkan akun..." : "Menghubungkan...", Theme.TextMuted);
            try
            {
                var session = _registerMode
                    ? await _api.RegisterAsync(url, _displayNameBox.Text, user, _emailBox.Text, pw, _confirmBox.Text, _inviteBox.Text)
                    : await _api.LoginAsync(url, user, pw);

                SessionStore.Save(session);
                _session = session;
                _passBox.Text = "";
                _confirmBox.Text = "";
                ShowSignedIn(session);
            }
            catch (Exception ex)
            {
                SetStatus("Gagal: " + ex.Message, Theme.Err);
            }
            finally
            {
                _submitBtn.Enabled = true;
            }
        }

        private async Task RefreshProfileAsync()
        {
            if (_session == null) return;
            try
            {
                var me = await _api.GetMeAsync(_session);
                _session.DisplayName = ApiClient.GetStr(me, "display_name", _session.Username);
                _session.Email = ApiClient.GetStr(me, "email", _session.Email);
                _session.Role = ApiClient.GetStr(me, "role", _session.Role);
                SessionStore.Save(_session);
                ShowSignedIn(_session);
            }
            catch (Exception ex)
            {
                if (ex.Message.IndexOf("401", StringComparison.OrdinalIgnoreCase) >= 0 ||
                    ex.Message.IndexOf("revoked", StringComparison.OrdinalIgnoreCase) >= 0 ||
                    ex.Message.IndexOf("expired", StringComparison.OrdinalIgnoreCase) >= 0)
                {
                    SessionStore.Clear();
                    _session = null;
                    ShowAuth(false);
                    SetStatus("Sesi telah berakhir atau dicabut. Silakan login kembali.", Theme.Err);
                }
                else
                {
                    SetStatus("Gagal refresh profil: " + ex.Message, Theme.Err);
                }
            }
        }

        private async Task LogoutAsync()
        {
            if (_session != null) await _api.LogoutAsync(_session);
            SessionStore.Clear();
            _session = null;
            ShowAuth(false);
            SetStatus("Berhasil keluar & sesi server dicabut.", Theme.TextMuted);
            var t3 = CheckServerStatusAsync();
        }

        private void OpenDashboardWindow()
        {
            var url = (_session != null ? _session.ServerUrl : _serverBox.Text).Trim().TrimEnd('/');
            var edgePath = @"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe";
            try
            {
                if (File.Exists(edgePath))
                {
                    Process.Start(new ProcessStartInfo
                    {
                        FileName = edgePath,
                        Arguments = "--app=\"" + url + "\"",
                        UseShellExecute = true
                    });
                }
                else
                {
                    Process.Start(new ProcessStartInfo { FileName = url, UseShellExecute = true });
                }
            }
            catch (Exception ex)
            {
                SetStatus("Gagal membuka dashboard: " + ex.Message, Theme.Err);
            }
        }

        private void SetStatus(string text, Color color)
        {
            _statusLabel.Text = text;
            _statusLabel.ForeColor = color;
        }
    }

    internal static class Program
    {
        [STAThread]
        private static void Main()
        {
            // Required on .NET Framework 4.x so HTTPS handshakes to Cloudflare Tunnel use TLS 1.2+
            ServicePointManager.SecurityProtocol |= SecurityProtocolType.Tls12;
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            Application.Run(new MainForm());
        }
    }
}
