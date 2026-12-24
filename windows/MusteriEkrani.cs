// Kasanın arkasındaki rakamlı müşteri ekranı (seri/COM port).
using System;
using System.Drawing;
using System.Globalization;
using System.IO;
using System.IO.Ports;
using System.Text;
using System.Threading.Tasks;
using System.Windows.Forms;

class CustomerDisplay
{
    public string Port = "";
    public int Baud = 2400;
    public int Kind = 0;
    public static readonly int[] Bauds = { 2400, 9600, 4800, 19200 };
    public static readonly string[] Kinds = { "Rakam ekranı (ESC Q A)", "Yazı ekranı (ESC/POS)", "Yalnız rakam" };
    readonly string file = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "SeyirCafeVeri", "ekran.txt");
    readonly object gate = new object();
    Task queue = Task.FromResult(0);

    public CustomerDisplay()
    {
        try
        {
            var p = File.ReadAllText(file).Trim().Split(';');
            Port = p[0];
            Baud = int.Parse(p[1]);
            Kind = int.Parse(p[2]);
        }
        catch { }
    }

    public void Save()
    {
        Directory.CreateDirectory(Path.GetDirectoryName(file));
        File.WriteAllText(file, Port + ";" + Baud + ";" + Kind);
    }

    // Ayar yapılmadıysa hiçbir porta dokunmaz. Yazma arka planda, sırayla yapılır.
    public void Show(decimal amount, bool wait = false)
    {
        string port = Port; int baud = Baud, kind = Kind;
        if (port.Length == 0) return;
        lock (gate) queue = queue.ContinueWith(_ => { try { Send(port, baud, kind, amount); } catch { } });
        if (wait) queue.Wait(1500);
    }

    public static void Send(string port, int baud, int kind, decimal amount)
    {
        var text = Math.Max(0, amount).ToString("0.00", CultureInfo.InvariantCulture);
        string data;
        if (kind == 0) data = "\x1b@" + "\x1bs2" + "\x1bQA" + text + "\r";   // sıfırla, "toplam" ışığı, tutar
        else if (kind == 1) data = "\x0c" + text.PadLeft(20);
        else data = "\x0c" + text + "\r";
        using (var sp = new SerialPort(port, baud, Parity.None, 8, StopBits.One))
        {
            sp.WriteTimeout = 800;
            sp.DtrEnable = true;
            sp.RtsEnable = true;
            sp.Open();
            var bytes = Encoding.ASCII.GetBytes(data);
            sp.Write(bytes, 0, bytes.Length);
            System.Threading.Thread.Sleep(60);
        }
    }
}

class DisplayForm : Form
{
    readonly CustomerDisplay display;
    readonly ComboBox port = Box(), baud = Box(), kind = Box();
    readonly Label info = new Label { AutoSize = false, Width = 420, Height = 70 };
    int step = -1;

    static ComboBox Box() { return new ComboBox { DropDownStyle = ComboBoxStyle.DropDownList, Width = 300 }; }

    public DisplayForm(CustomerDisplay d)
    {
        display = d;
        Text = "Müşteri ekranı (fiyat)";
        Font = new Font("Segoe UI", 11f);
        AutoScaleMode = AutoScaleMode.Dpi;
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = MinimizeBox = false;
        StartPosition = FormStartPosition.CenterParent;
        AutoSize = true;
        AutoSizeMode = AutoSizeMode.GrowAndShrink;

        port.Items.Add("Kapalı");
        var names = SerialPort.GetPortNames();
        Array.Sort(names);
        foreach (var n in names) port.Items.Add(n);
        foreach (var b in CustomerDisplay.Bauds) baud.Items.Add(b);
        foreach (var k in CustomerDisplay.Kinds) kind.Items.Add(k);
        port.SelectedIndex = Math.Max(0, port.Items.IndexOf(d.Port));
        baud.SelectedIndex = Math.Max(0, Array.IndexOf(CustomerDisplay.Bauds, d.Baud));
        kind.SelectedIndex = Math.Max(0, Math.Min(d.Kind, CustomerDisplay.Kinds.Length - 1));

        var panel = new FlowLayoutPanel { FlowDirection = FlowDirection.TopDown, AutoSize = true, Padding = new Padding(16), WrapContents = false };
        panel.Controls.Add(new Label { Text = "Bağlantı noktası", AutoSize = true });
        panel.Controls.Add(port);
        panel.Controls.Add(new Label { Text = "Hız", AutoSize = true });
        panel.Controls.Add(baud);
        panel.Controls.Add(new Label { Text = "Ekran türü", AutoSize = true });
        panel.Controls.Add(kind);
        info.Text = names.Length == 0
            ? "Bu bilgisayarda COM portu görünmüyor. Ekranın sürücüsü kurulu olmayabilir."
            : "\"Sıradaki ayarı dene\" düğmesine, arkadaki ekranda 1234.00 görünene kadar basın; sonra Kaydet.";
        panel.Controls.Add(info);
        panel.Controls.Add(Btn("Sıradaki ayarı dene", (s, e) => Next()));
        panel.Controls.Add(Btn("Seçili ayarı dene", (s, e) => Try()));
        panel.Controls.Add(Btn("Kaydet", (s, e) =>
        {
            display.Port = port.SelectedIndex <= 0 ? "" : (string)port.SelectedItem;
            display.Baud = CustomerDisplay.Bauds[baud.SelectedIndex];
            display.Kind = kind.SelectedIndex;
            display.Save();
            display.Show(0);
            Close();
        }));
        Controls.Add(panel);
    }

    static Button Btn(string text, EventHandler click)
    {
        var b = new Button { Text = text, Width = 300, Height = 40 };
        b.Click += click;
        return b;
    }

    // her port × tür × hız birleşimini sırayla seçip dener
    void Next()
    {
        int ports = port.Items.Count - 1;
        if (ports <= 0) return;
        int total = ports * 2 * CustomerDisplay.Kinds.Length;   // önce en yaygın iki hız
        step = (step + 1) % total;
        baud.SelectedIndex = step % 2;
        kind.SelectedIndex = (step / 2) % CustomerDisplay.Kinds.Length;
        port.SelectedIndex = 1 + step / (2 * CustomerDisplay.Kinds.Length);
        Try((step + 1) + " / " + total + ": ");
    }

    void Try(string prefix = "")
    {
        if (port.SelectedIndex <= 0) { info.Text = "Önce bir bağlantı noktası seçin."; return; }
        var p = (string)port.SelectedItem;
        try
        {
            CustomerDisplay.Send(p, CustomerDisplay.Bauds[baud.SelectedIndex], kind.SelectedIndex, 1234m);
            info.Text = prefix + p + " denendi. Arkadaki ekranda 1234.00 yazıyorsa Kaydet'e basın.";
        }
        catch (Exception ex)
        {
            info.Text = prefix + p + " açılamadı: eski kasa programı açıksa kapatın. " + ex.Message;
        }
    }
}
