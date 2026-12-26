// SEYİR CAFE Windows programı: canlı siteyi kendi penceresinde açar; oturum bu bilgisayarda saklanır.
using System;
using System.Diagnostics;
using System.Drawing;
using System.Globalization;
using System.IO;
using System.Runtime.InteropServices;
using System.Threading;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

static class Program
{
    public const string Title = "SEYİR CAFE";
    public const string Url = "https://uzeyirmanaz.github.io/seyircafe/";

    [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern IntPtr FindWindow(string cls, string name);
    [DllImport("user32.dll")] static extern bool SetForegroundWindow(IntPtr h);
    [DllImport("user32.dll")] static extern bool ShowWindow(IntPtr h, int cmd);

    [STAThread]
    static void Main()
    {
        bool first;
        using (var mutex = new Mutex(true, "SeyirCafeProgram", out first))
        {
            if (!first)   // zaten açıksa onu öne getir
            {
                var h = FindWindow(null, Title);
                if (h != IntPtr.Zero) { ShowWindow(h, 9); SetForegroundWindow(h); }
                return;
            }
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            Application.Run(new MainForm());
        }
    }
}

class MainForm : Form
{
    readonly WebView2 web = new WebView2 { Dock = DockStyle.Fill };
    FormBorderStyle oldBorder;
    FormWindowState oldState;
    bool full;
    readonly CustomerDisplay display = new CustomerDisplay();

    void ShowDisplaySettings()
    {
        using (var f = new DisplayForm(display)) f.ShowDialog(this);
    }

    public MainForm()
    {
        Text = Program.Title;
        Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath);
        MinimumSize = new Size(900, 600);
        Size = new Size(1280, 800);
        StartPosition = FormStartPosition.CenterScreen;
        WindowState = FormWindowState.Maximized;
        BackColor = Color.White;
        web.KeyDown += (s, e) =>
        {
            if (e.KeyCode == Keys.F11) { e.Handled = true; SetFull(!full); }
            if (e.KeyCode == Keys.F9) { e.Handled = true; BeginInvoke((Action)ShowDisplaySettings); }
        };
        FormClosing += (s, e) => display.Show(0, true);
        Controls.Add(web);
        Load += async (s, e) =>
        {
            try
            {
                var data = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "SeyirCafeVeri");
                // sesli uyarı tıklama beklemesin; pencere simge durumundayken de eşitleme ve uyarı sürsün
                var args = "--autoplay-policy=no-user-gesture-required --disable-background-timer-throttling --disable-renderer-backgrounding --disable-backgrounding-occluded-windows";
                if (Environment.GetEnvironmentVariable("GITHUB_ACTIONS") == "true") args += " --remote-debugging-port=9222";   // yalnızca derleme sunucusundaki otomatik denetim
                var opt = new CoreWebView2EnvironmentOptions(args);
                var env = await CoreWebView2Environment.CreateAsync(null, data, opt);
                await web.EnsureCoreWebView2Async(env);
                Setup(web.CoreWebView2);
                web.CoreWebView2.Navigate(Program.Url);
            }
            catch (Exception ex)
            {
                if (MessageBox.Show("Programın çalışması için Microsoft Edge WebView2 gerekiyor. İndirme sayfası açılsın mı?\n\n" + ex.Message,
                        Program.Title, MessageBoxButtons.YesNo, MessageBoxIcon.Warning) == DialogResult.Yes)
                    Process.Start("https://go.microsoft.com/fwlink/p/?LinkId=2124703");
                Close();
            }
        };
    }

    void Setup(CoreWebView2 core)
    {
        var st = core.Settings;
        st.UserAgent = st.UserAgent + " SeyirPC SeyirEkran";
        // sayfa müşteri ekranına tutar gönderir
        core.WebMessageReceived += (s, e) =>
        {
            Uri from;
            if (!Uri.TryCreate(e.Source, UriKind.Absolute, out from) || from.Host != new Uri(Program.Url).Host) return;
            string m;
            try { m = e.TryGetWebMessageAsString(); } catch { return; }
            decimal v;
            if (m == "ekran-ayari") BeginInvoke((Action)ShowDisplaySettings);
            else if (m == "tam:1" || m == "tam:0") BeginInvoke((Action)(() => SetFull(m == "tam:1")));
            else if (m != null && m.StartsWith("tutar:") && decimal.TryParse(m.Substring(6), NumberStyles.Number, CultureInfo.InvariantCulture, out v)) display.Show(v);
        };
        st.IsStatusBarEnabled = false;
        st.AreDevToolsEnabled = false;
        st.IsSwipeNavigationEnabled = false;   // kaydırma sayfanın kendisinde

        core.PermissionRequested += (s, e) => { if (e.PermissionKind == CoreWebView2PermissionKind.Notifications || (e.PermissionKind == CoreWebView2PermissionKind.Microphone && e.Uri.StartsWith("https://uzeyirmanaz.github.io/"))) e.State = CoreWebView2PermissionState.Allow; };

        // dış bağlantılar (WhatsApp, harita…) bilgisayarın tarayıcısında açılsın; Google girişi içeride kalır
        core.NewWindowRequested += (s, e) =>
        {
            Uri u;
            if (!Uri.TryCreate(e.Uri, UriKind.Absolute, out u) || (u.Scheme != "http" && u.Scheme != "https")) return;
            if (u.Host.EndsWith("google.com") || u.Host.EndsWith("firebaseapp.com")) return;
            e.Handled = true;
            Process.Start(u.AbsoluteUri);
        };
        core.NavigationStarting += (s, e) =>
        {
            Uri u;
            if (!e.IsUserInitiated || !Uri.TryCreate(e.Uri, UriKind.Absolute, out u)) return;
            if ((u.Scheme == "http" || u.Scheme == "https") && u.Host != new Uri(Program.Url).Host) { e.Cancel = true; Process.Start(u.AbsoluteUri); }
        };
        core.NavigationCompleted += (s, e) =>
        {
            if (e.IsSuccess || e.WebErrorStatus == CoreWebView2WebErrorStatus.OperationCanceled) return;
            core.NavigateToString("<meta charset=utf-8><body style='font-family:Segoe UI;text-align:center;padding-top:20vh;color:#0F1A2C'>" +
                "<h2>İnternet bağlantısı yok</h2><p>Bağlantı gelince program kendiliğinden açılır.</p>" +
                "<button style='font-size:18px;padding:12px 28px' onclick=\"location.href='" + Program.Url + "'\">Tekrar dene</button>" +
                "<script>setTimeout(function(){location.href='" + Program.Url + "'},8000)</script>");
        };
        core.ContainsFullScreenElementChanged += (s, e) => SetFull(core.ContainsFullScreenElement);
        core.ProcessFailed += (s, e) => { try { core.Reload(); } catch { } };
    }

    void SetFull(bool on)
    {
        if (on == full) return;
        full = on;
        if (on) { oldBorder = FormBorderStyle; oldState = WindowState; WindowState = FormWindowState.Normal; FormBorderStyle = FormBorderStyle.None; WindowState = FormWindowState.Maximized; }
        else { FormBorderStyle = oldBorder; WindowState = oldState; }
    }
}
