package qrsnip;

import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FileDialog;
import java.awt.Font;
import java.awt.Image;
import java.awt.KeyboardFocusManager;
import java.awt.Point;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.dnd.DnDConstants;
import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetAdapter;
import java.awt.dnd.DropTargetDropEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;

import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;
import javax.swing.Timer;

final class MainFrame extends JFrame {
    interface Browser {
        void open(URI uri) throws Exception;
    }

    private static final String USAGE =
            "① 범위 지정: QR이 있는 부분을 드래그합니다.\n"
            + "② 창 선택: 원하는 창에 마우스를 올리고 클릭합니다.\n"
            + "③ 전체 화면: 누르면 바로 화면 전체에서 QR을 찾습니다.\n"
            + "④ 클립보드: 복사한 이미지에서 찾습니다. (Ctrl+V도 가능)\n"
            + "⑤ 이미지 파일: 파일을 고르거나 이 창에 끌어다 놓습니다.\n\n"
            + "• QR을 찾으면 주소가 브라우저에서 바로 열립니다.\n"
            + "• QR이 여러 개면 목록에서 고를 수 있습니다.\n"
            + "• 캡처 취소: ESC 또는 마우스 오른쪽 버튼\n"
            + "• Ctrl+Alt 단축키는 창을 최소화해도 동작합니다.";

    private final double scale = WinApi.screenScale();
    private final Font font = new Font("맑은 고딕", Font.PLAIN, (int) Math.round(12.7 * scale));
    private final Browser browser;
    private final JPanel panel = new JPanel(null);
    final JLabel status = new JLabel("원하는 방식을 선택하세요.");
    final JTextField result = new JTextField();
    private final JButton copy = new JButton("복사");
    private boolean busy;

    MainFrame(Browser browser) {
        super("QR 캡처 (Java)");
        this.browser = browser;
        panel.setPreferredSize(new Dimension(px(680), px(324)));

        addMode(0, "① 범위 지정  (Ctrl+Alt+Q)", this::captureRegion);
        addMode(1, "② 창 선택  (Ctrl+Alt+W)", this::captureWindow);
        addMode(2, "③ 전체 화면  (Ctrl+Alt+E)", this::captureFullScreen);
        addMode(3, "④ 클립보드 이미지  (Ctrl+V)", this::readClipboard);
        addMode(4, "⑤ 이미지 파일 열기", this::openImageFile);

        JPanel help = new JPanel(null);
        help.setBorder(BorderFactory.createTitledBorder(null, "사용 방법", 0, 0, font));
        JTextArea usage = new JTextArea(USAGE);
        usage.setEditable(false);
        usage.setFocusable(false);
        usage.setOpaque(false);
        place(help, usage, 12, 26, 394, 196);
        place(panel, help, 254, 6, 414, 230);

        place(panel, status, 12, 246, 656, 24);
        result.setEditable(false);
        result.setDropTarget(null); // 입력칸 위에 놓아도 창이 파일을 받게 한다
        place(panel, result, 12, 280, 576, 26);
        copy.setEnabled(false);
        copy.addActionListener(e -> copyResult());
        place(panel, copy, 596, 279, 72, 28);

        setContentPane(panel);
        setResizable(false);
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        pack();
        setLocationRelativeTo(null);

        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(e -> {
            boolean paste = e.getID() == KeyEvent.KEY_PRESSED && e.getKeyCode() == KeyEvent.VK_V
                    && e.isControlDown() && !e.isAltDown() && !e.isShiftDown() && isFocused();
            if (paste) readClipboard();
            return paste;
        });
        new DropTarget(panel, new DropTargetAdapter() {
            @Override public void drop(DropTargetDropEvent e) {
                e.acceptDrop(DnDConstants.ACTION_COPY);
                File file = null;
                try {
                    file = firstFile(e.getTransferable());
                } catch (Exception ignored) {
                    // 아래에서 안내한다.
                }
                e.dropComplete(file != null);
                if (file == null) report("이미지 파일을 끌어다 놓아 주세요.", "");
                else openFile(file);
            }
        });
    }

    private int px(int value) {
        return (int) Math.round(value * scale);
    }

    private void place(Container parent, Component c, int x, int y, int w, int h) {
        c.setFont(font);
        c.setBounds(px(x), px(y), px(w), px(h));
        parent.add(c);
    }

    private void addMode(int index, String text, Runnable action) {
        JButton button = new JButton(text);
        button.setHorizontalAlignment(SwingConstants.LEFT);
        button.addActionListener(e -> action.run());
        place(panel, button, 12, 12 + index * 45, 230, 40);
    }

    // ---- 다섯 가지 모드 ----

    void runHotkey(int id) {
        if (id == 0) captureRegion();
        else if (id == 1) captureWindow();
        else if (id == 2) captureFullScreen();
    }

    private void captureRegion() {
        whileHidden(() -> new Overlay(false, image -> captured(image, false)).setVisible(true));
    }

    private void captureWindow() {
        whileHidden(() -> new Overlay(true, image -> captured(image, true)).setVisible(true));
    }

    private void captureFullScreen() {
        whileHidden(() -> captured(Overlay.captureScreen(), true));
    }

    private void readClipboard() {
        if (busy) return;
        try {
            Transferable data = Toolkit.getDefaultToolkit().getSystemClipboard().getContents(null);
            File file = firstFile(data);
            if (file != null) {
                openFile(file);
            } else if (data != null && data.isDataFlavorSupported(DataFlavor.imageFlavor)) {
                BufferedImage image = toBuffered((Image) data.getTransferData(DataFlavor.imageFlavor));
                scan(() -> image, true);
            } else {
                report("클립보드에 이미지가 없습니다. 이미지를 먼저 복사하세요.", "");
            }
        } catch (Exception ex) {
            report("클립보드를 읽지 못했습니다. 다시 시도해 주세요.", "");
        }
    }

    private void openImageFile() {
        if (busy) return;
        FileDialog dialog = new FileDialog(this, "QR이 있는 이미지 선택", FileDialog.LOAD);
        dialog.setFile("*.png;*.jpg;*.jpeg;*.bmp;*.gif;*.tif;*.tiff");
        dialog.setVisible(true);
        File[] files = dialog.getFiles();
        if (files.length > 0) openFile(files[0]);
    }

    void openFile(File file) {
        scan(() -> {
            BufferedImage image = null;
            try {
                image = ImageIO.read(file);
            } catch (IOException ignored) {
                // 아래에서 안내한다.
            }
            if (image == null) throw new IOException("이미지를 열 수 없습니다: " + file.getName());
            return image;
        }, true);
    }

    private static File firstFile(Transferable data) throws Exception {
        if (data == null || !data.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) return null;
        List<?> files = (List<?>) data.getTransferData(DataFlavor.javaFileListFlavor);
        return files.isEmpty() ? null : (File) files.get(0);
    }

    private static BufferedImage toBuffered(Image image) {
        if (image instanceof BufferedImage) return (BufferedImage) image;
        BufferedImage copy = new BufferedImage(image.getWidth(null), image.getHeight(null), BufferedImage.TYPE_INT_ARGB);
        copy.createGraphics().drawImage(image, 0, 0, null);
        return copy;
    }

    // ---- 캡처와 인식 ----

    private interface Task {
        void run() throws Exception;
    }

    private Point hiddenFrom; // 캡처 중 숨기기 전의 창 위치

    /** 이 창이 캡처에 찍히지 않도록 화면 밖으로 옮긴 뒤 캡처를 시작한다. 끝나면 captured가 불린다. */
    private void whileHidden(Task task) {
        if (busy) return;
        busy = true;
        if ((getExtendedState() & ICONIFIED) == 0) {
            hiddenFrom = getLocation();
            setLocation(-32000, -32000);
        }
        Timer timer = new Timer(150, e -> {
            try {
                task.run();
            } catch (Exception ex) {
                captured(null, false);
                report("화면을 캡처하지 못했습니다: " + ex.getMessage(), "");
            }
        });
        timer.setRepeats(false);
        timer.start();
    }

    private void captured(BufferedImage image, boolean all) {
        if (hiddenFrom != null) {
            setLocation(hiddenFrom);
            hiddenFrom = null;
        }
        busy = false;
        if (image != null) scan(() -> image, all);
    }

    private void scan(Callable<BufferedImage> source, boolean all) {
        if (busy) return;
        busy = true;
        setResult("QR을 찾는 중입니다...", "");
        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        new SwingWorker<List<String>, Void>() {
            @Override protected List<String> doInBackground() throws Exception {
                return QrDecoder.decode(source.call(), all);
            }

            @Override protected void done() {
                setCursor(Cursor.getDefaultCursor());
                try {
                    showTexts(get());
                } catch (ExecutionException ex) {
                    Throwable cause = ex.getCause();
                    report(cause instanceof IOException ? cause.getMessage() : "오류: " + cause, "");
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } finally {
                    busy = false;
                }
            }
        }.execute();
    }

    // ---- 결과 표시 ----

    private void showTexts(List<String> texts) {
        if (texts.isEmpty()) {
            report("QR 코드를 찾지 못했습니다. QR 전체가 크고 선명하게 보이도록 한 뒤 다시 시도하세요.", "");
            return;
        }
        String text = texts.size() == 1 ? texts.get(0) : choose(texts);
        if (text == null) {
            setResult("취소했습니다.", "");
            return;
        }
        URI uri = QrDecoder.toWebUrl(text);
        if (uri == null) {
            report("웹 주소가 아닌 QR입니다. 내용은 아래와 같습니다.", text);
            return;
        }
        setResult("주소를 열었습니다.", uri.toString());
        try {
            browser.open(uri);
        } catch (Exception ex) {
            report("브라우저를 열지 못했습니다: " + ex.getMessage(), uri.toString());
        }
    }

    static void openInBrowser(URI uri) throws IOException {
        Desktop.getDesktop().browse(uri);
    }

    /** QR이 여러 개일 때 하나를 고르게 한다. 취소하면 null. */
    private String choose(List<String> texts) {
        JList<String> list = new JList<>(texts.toArray(new String[0]));
        list.setFont(font);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setSelectedIndex(0);
        JScrollPane scroll = new JScrollPane(list);
        scroll.setPreferredSize(new Dimension(px(456), px(160)));
        JOptionPane pane = new JOptionPane(scroll, JOptionPane.PLAIN_MESSAGE, JOptionPane.DEFAULT_OPTION,
                null, new Object[] { "열기", "취소" }, "열기");
        list.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) pane.setValue("열기");
            }
        });
        bringToUser();
        JDialog dialog = pane.createDialog(this, "QR 코드 " + texts.size() + "개를 찾았습니다");
        dialog.setAlwaysOnTop(true);
        dialog.setVisible(true);
        dialog.dispose();
        return "열기".equals(pane.getValue()) ? list.getSelectedValue() : null;
    }

    private void copyResult() {
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(result.getText()), null);
            status.setText("복사했습니다.");
        } catch (IllegalStateException ex) { // 다른 프로그램이 클립보드를 사용 중
            status.setText("복사하지 못했습니다. 다시 시도해 주세요.");
        }
    }

    private void setResult(String message, String text) {
        status.setText(message);
        result.setText(text);
        result.setCaretPosition(0);
        copy.setEnabled(!text.isEmpty());
    }

    /** 사용자가 봐야 하는 결과이므로 최소화되어 있어도 창을 띄운다. */
    private void report(String message, String text) {
        setResult(message, text);
        bringToUser();
    }

    private void bringToUser() {
        if ((getExtendedState() & ICONIFIED) != 0) setExtendedState(NORMAL);
        WinApi.bringToFront(this);
    }

    void showFromOtherInstance() {
        if (hiddenFrom == null && !busy) bringToUser();
    }

    void showHotkeyFailure(List<String> keys) {
        status.setText("다른 프로그램이 쓰고 있어 사용할 수 없는 단축키: " + String.join(", ", keys));
    }
}
