package qrsnip;

import javax.swing.SwingUtilities;
import javax.swing.UIManager;

public final class Main {
    private static MainFrame frame; // EDT에서만 사용

    private Main() { }

    public static void main(String[] args) {
        // 자바의 자동 확대를 끄면 좌표가 실제 픽셀과 같아져 배율이 달라도 캡처가 정확하다.
        // 창 크기는 MainFrame이 화면 배율에 맞춰 직접 조절한다. (화면 기능을 쓰기 전에 설정해야 한다)
        System.setProperty("sun.java2d.uiScale", "1");

        boolean first = WinApi.claimSingleInstance(() -> SwingUtilities.invokeLater(() -> {
            if (frame != null) frame.showFromOtherInstance();
        }));
        if (!first) return;

        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (Exception ignored) {
                // 기본 모양으로 계속한다.
            }
            frame = new MainFrame(MainFrame::openInBrowser);
            frame.setVisible(true);
            WinApi.listenHotkeys("QWE",
                    id -> SwingUtilities.invokeLater(() -> frame.runHotkey(id)),
                    failed -> SwingUtilities.invokeLater(() -> frame.showHotkeyFailure(failed)));
        });
    }
}
