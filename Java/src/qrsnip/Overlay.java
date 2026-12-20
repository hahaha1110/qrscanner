package qrsnip;

import java.awt.AWTException;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.MouseInfo;
import java.awt.Point;
import java.awt.PointerInfo;
import java.awt.Rectangle;
import java.awt.Robot;
import java.awt.event.ActionEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;

/** 정지된 화면 위에서 드래그로 영역을 고르거나 클릭으로 창을 고르는 전체 화면 창. */
final class Overlay extends JFrame {
    private final BufferedImage screen;
    private final BufferedImage dimmed;
    private final List<Rectangle> windows; // null이면 범위 지정 모드
    private final Consumer<BufferedImage> onDone; // 취소하면 null을 넘긴다
    final Canvas canvas = new Canvas();
    private Point start;
    private Rectangle selection = new Rectangle();
    private boolean finished;

    /** 모든 모니터를 합친 영역. */
    static Rectangle virtualScreen() {
        Rectangle all = new Rectangle();
        for (GraphicsDevice d : GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices())
            all = all.union(d.getDefaultConfiguration().getBounds());
        return all;
    }

    static BufferedImage captureScreen() throws AWTException {
        return new Robot().createScreenCapture(virtualScreen());
    }

    Overlay(boolean pickWindow, Consumer<BufferedImage> onDone) throws AWTException {
        this.onDone = onDone;
        Rectangle area = virtualScreen();
        windows = pickWindow ? new ArrayList<>() : null;
        if (pickWindow) {
            for (Rectangle w : WinApi.visibleWindows()) {
                Rectangle r = w.intersection(area);
                r.translate(-area.x, -area.y);
                if (r.width >= 10 && r.height >= 10) windows.add(r);
            }
        }
        screen = captureScreen();
        dimmed = new BufferedImage(area.width, area.height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dimmed.createGraphics();
        g.drawImage(screen, 0, 0, null);
        g.setColor(new Color(0, 0, 0, 110));
        g.fillRect(0, 0, area.width, area.height);
        g.dispose();

        setUndecorated(true);
        setType(Type.UTILITY); // 작업 표시줄에 나타나지 않게 한다
        setAlwaysOnTop(true);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setContentPane(canvas);
        setBounds(area);
        canvas.setCursor(Cursor.getPredefinedCursor(pickWindow ? Cursor.HAND_CURSOR : Cursor.CROSSHAIR_CURSOR));
        canvas.addMouseListener(canvas.mouse);
        canvas.addMouseMotionListener(canvas.mouse);

        getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke("ESCAPE"), "cancel");
        getRootPane().getActionMap().put("cancel", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { finish(null); }
        });
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) { finish(null); }
            @Override public void windowOpened(WindowEvent e) {
                WinApi.bringToFront(Overlay.this);
                PointerInfo pointer = MouseInfo.getPointerInfo();
                if (windows == null || pointer == null) return;
                Point p = pointer.getLocation();
                SwingUtilities.convertPointFromScreen(p, canvas);
                highlightWindow(p);
            }
        });
    }

    private void finish(Rectangle area) {
        if (finished) return;
        finished = true;
        BufferedImage captured = null;
        if (area != null) {
            captured = new BufferedImage(area.width, area.height, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = captured.createGraphics();
            g.drawImage(screen, -area.x, -area.y, null);
            g.dispose();
        }
        dispose();
        onDone.accept(captured);
    }

    private void highlightWindow(Point p) {
        Rectangle target = new Rectangle();
        for (Rectangle w : windows) {
            if (w.contains(p)) {
                target = w;
                break;
            }
        }
        if (!target.equals(selection)) setSelection(target);
    }

    private void dragTo(Point p) {
        setSelection(new Rectangle(Math.min(start.x, p.x), Math.min(start.y, p.y),
                Math.abs(start.x - p.x), Math.abs(start.y - p.y)));
    }

    private void setSelection(Rectangle area) {
        Rectangle old = selection;
        selection = area.intersection(new Rectangle(screen.getWidth(), screen.getHeight()));
        for (Rectangle r : new Rectangle[] { old, selection })
            canvas.repaint(r.x - 4, r.y - 4, r.width + 8, r.height + 8);
    }

    final class Canvas extends JComponent {
        final MouseAdapter mouse = new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) {
                if (SwingUtilities.isRightMouseButton(e)) {
                    finish(null);
                } else if (SwingUtilities.isLeftMouseButton(e)) {
                    if (windows == null) {
                        start = e.getPoint();
                        dragTo(start);
                    } else {
                        highlightWindow(e.getPoint());
                        if (!selection.isEmpty()) finish(selection);
                    }
                }
            }

            @Override public void mouseMoved(MouseEvent e) {
                if (windows != null) highlightWindow(e.getPoint());
            }

            @Override public void mouseDragged(MouseEvent e) {
                if (start != null) dragTo(e.getPoint());
            }

            @Override public void mouseReleased(MouseEvent e) {
                if (start == null || !SwingUtilities.isLeftMouseButton(e)) return;
                dragTo(e.getPoint());
                // 너무 작으면 실수로 클릭한 것으로 보고 다시 드래그하게 둔다.
                if (selection.width >= 10 && selection.height >= 10) finish(selection);
                else setSelection(new Rectangle());
                start = null;
            }
        };

        @Override protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0;
            g.drawImage(dimmed, 0, 0, null);
            if (selection.isEmpty()) return;
            Rectangle s = selection;
            g.drawImage(screen, s.x, s.y, s.x + s.width, s.y + s.height,
                    s.x, s.y, s.x + s.width, s.y + s.height, null);
            g.setColor(new Color(0, 150, 255));
            g.setStroke(new BasicStroke(2));
            g.drawRect(s.x, s.y, s.width, s.height);
        }
    }
}
