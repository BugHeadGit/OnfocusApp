import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.regex.*;

public class Onfocus {
    static final Color BG = new Color(0x1E1F22), DOCK = new Color(0x2B2D31),
            TEXT = new Color(0xE8E8E8), ACCENT = new Color(0x3D6FD8), REC = new Color(0xD83D4B);

    final JFrame frame = new JFrame("Onfocus");
    final JComboBox<String> mic = new JComboBox<>(), fps = new JComboBox<>(new String[]{"30", "60", "24"});
    final JButton record = button("Mulai rekam", ACCENT);
    final JLabel status = label("Siap merekam"), folderLabel = label("");
    File folder = new File(System.getProperty("user.home"), "Videos/Onfocus");
    File appDir;
    Process engine;
    long startedAt;
    int restarts;
    BufferedImage shot;

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            try { new Onfocus().show(); }
            catch (Exception e) { JOptionPane.showMessageDialog(null, e.toString()); }
        });
    }

    static JLabel label(String s) { JLabel l = new JLabel(s); l.setForeground(TEXT); return l; }

    static JButton button(String s, Color c) {
        JButton b = new JButton(s);
        b.setBackground(c);
        b.setForeground(Color.WHITE);
        b.setOpaque(true);
        b.setBorder(new EmptyBorder(9, 14, 9, 14));
        return b;
    }

    static JPanel dock(String title, Component... items) {
        JPanel p = new JPanel(new GridLayout(0, 1, 0, 6));
        p.setBackground(DOCK);
        p.setBorder(new EmptyBorder(10, 10, 10, 10));
        JLabel h = label(title);
        h.setFont(h.getFont().deriveFont(Font.BOLD, 14f));
        p.add(h);
        for (Component c : items) p.add(c);
        JPanel wrap = new JPanel(new BorderLayout());
        wrap.setBackground(DOCK);
        wrap.add(p, BorderLayout.NORTH);
        return wrap;
    }

    void show() throws Exception {
        appDir = new File(Onfocus.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getParentFile();
        folder.mkdirs();
        folderLabel.setText(folder.getPath());
        folderLabel.setToolTipText(folder.getPath());
        loadMics();

        JPanel preview = new JPanel() {
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                if (shot == null) return;
                double s = Math.min((double) getWidth() / shot.getWidth(), (double) getHeight() / shot.getHeight());
                int w = (int) (shot.getWidth() * s), h = (int) (shot.getHeight() * s);
                ((Graphics2D) g).setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.drawImage(shot, (getWidth() - w) / 2, (getHeight() - h) / 2, w, h, null);
            }
        };
        preview.setBackground(Color.BLACK);
        Robot robot = new Robot();
        Rectangle screen = new Rectangle(Toolkit.getDefaultToolkit().getScreenSize());
        new javax.swing.Timer(250, e -> {
            if ((frame.getExtendedState() & Frame.ICONIFIED) != 0) return;
            shot = robot.createScreenCapture(screen);
            preview.repaint();
        }).start();

        JButton refresh = button("Muat ulang mikrofon", BG);
        refresh.addActionListener(e -> loadMics());
        JButton choose = button("Pilih folder", BG);
        choose.addActionListener(e -> {
            JFileChooser c = new JFileChooser(folder);
            c.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            if (c.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) {
                folder = c.getSelectedFile();
                folderLabel.setText(folder.getPath());
                folderLabel.setToolTipText(folder.getPath());
            }
        });
        JButton open = button("Buka hasil rekaman", BG);
        open.addActionListener(e -> {
            try { Desktop.getDesktop().open(folder); }
            catch (IOException x) { status.setText("Folder tidak bisa dibuka"); }
        });
        record.addActionListener(e -> { if (engine == null) start(); else stop(); });

        JPanel docks = new JPanel(new GridLayout(1, 4, 4, 0));
        docks.setBackground(BG);
        docks.add(dock("Sumber", label("Seluruh layar"), label("Video (FPS)"), fps));
        docks.add(dock("Audio", label("Mikrofon"), mic, refresh));
        docks.add(dock("Penyimpanan", folderLabel, choose, open));
        docks.add(dock("Kontrol", record, status));

        JPanel root = new JPanel(new BorderLayout(0, 6));
        root.setBackground(BG);
        root.setBorder(new EmptyBorder(8, 8, 8, 8));
        root.add(preview, BorderLayout.CENTER);
        root.add(docks, BorderLayout.SOUTH);

        frame.setIconImage(new ImageIcon(Onfocus.class.getResource("/logo.png")).getImage());
        frame.setContentPane(root);
        frame.setSize(1000, 680);
        frame.setLocationRelativeTo(null);
        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            public void windowClosing(WindowEvent e) {
                if (engine != null) {
                    stop();
                    try { engine.waitFor(); } catch (InterruptedException ignored) { }
                }
                System.exit(0);
            }
        });
        new javax.swing.Timer(500, e -> {
            if (engine == null || !record.isEnabled()) return;
            long s = (System.currentTimeMillis() - startedAt) / 1000;
            status.setText(String.format("Merekam %02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                    + (restarts > 0 ? " (disambung " + restarts + "x)" : ""));
        }).start();
        frame.setVisible(true);
    }

    void loadMics() {
        mic.removeAllItems();
        mic.addItem("Tanpa mikrofon");
        try {
            Process p = new ProcessBuilder(new File(appDir, "ffmpeg.exe").getPath(), "-hide_banner",
                    "-list_devices", "true", "-f", "dshow", "-i", "dummy").redirectErrorStream(true).start();
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
            Pattern device = Pattern.compile("\"(.+)\" \\(audio\\)");
            for (String line; (line = r.readLine()) != null; ) {
                Matcher m = device.matcher(line);
                if (m.find()) mic.addItem(m.group(1));
            }
        } catch (IOException e) { status.setText("ffmpeg.exe tidak ditemukan"); }
    }

    void start() {
        folder.mkdirs();
        try {
            String device = mic.getSelectedIndex() <= 0 ? "-" : (String) mic.getSelectedItem();
            engine = new ProcessBuilder(new File(appDir, "onfocus-engine.exe").getPath(),
                    folder.getPath(), (String) fps.getSelectedItem(), device).redirectErrorStream(true).start();
        } catch (IOException e) { status.setText("onfocus-engine.exe tidak ditemukan"); return; }
        startedAt = System.currentTimeMillis();
        restarts = 0;
        record.setText("Berhenti rekam");
        record.setBackground(REC);
        Process current = engine;
        new Thread(() -> {
            String error = null;
            try (BufferedReader r = new BufferedReader(new InputStreamReader(current.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = r.readLine()) != null; ) {
                    if (line.equals("RESTART")) SwingUtilities.invokeLater(() -> restarts++);
                    if (line.startsWith("ERROR ")) error = line.substring(6);
                }
            } catch (IOException ignored) { }
            String result = error;
            SwingUtilities.invokeLater(() -> {
                engine = null;
                record.setEnabled(true);
                record.setText("Mulai rekam");
                record.setBackground(ACCENT);
                status.setText(result == null ? "Rekaman tersimpan" : result);
                status.setToolTipText(status.getText());
                if (result != null) JOptionPane.showMessageDialog(frame, result);
            });
        }).start();
    }

    void stop() {
        record.setEnabled(false);
        status.setText("Menyimpan...");
        try {
            engine.getOutputStream().write("stop\n".getBytes());
            engine.getOutputStream().flush();
        } catch (IOException e) { engine.destroy(); }
    }
}
