package qrsnip;

import java.awt.Rectangle;
import java.awt.Window;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.GDI32;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.HDC;
import com.sun.jna.platform.win32.WinDef.HWND;
import com.sun.jna.platform.win32.WinDef.RECT;
import com.sun.jna.platform.win32.WinError;
import com.sun.jna.platform.win32.WinNT.HANDLE;
import com.sun.jna.platform.win32.WinUser;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;

/** 자바 표준 기능에 없는 Windows 기능: 전역 단축키, 창 목록, 중복 실행 방지. */
final class WinApi {
    interface Dwm extends StdCallLibrary {
        Dwm INSTANCE = Native.load("dwmapi", Dwm.class);
        int DwmGetWindowAttribute(HWND hwnd, int attribute, IntByReference value, int size);
        int DwmGetWindowAttribute(HWND hwnd, int attribute, RECT value, int size);
    }

    interface User32Ex extends StdCallLibrary {
        User32Ex INSTANCE = Native.load("user32", User32Ex.class);
        boolean IsIconic(HWND hwnd);
        boolean AllowSetForegroundWindow(int pid);
    }

    private WinApi() { }

    /** 화면 배율(100% = 1.0). */
    static double screenScale() {
        HDC dc = User32.INSTANCE.GetDC(null);
        try {
            return GDI32.INSTANCE.GetDeviceCaps(dc, 88) / 96.0; // LOGPIXELSX
        } finally {
            User32.INSTANCE.ReleaseDC(null, dc);
        }
    }

    /** 첫 실행이면 true. 이미 실행 중이면 기존 프로그램에 창을 띄우라고 알리고 false를 돌려준다. */
    static boolean claimSingleInstance(Runnable onShow) {
        Kernel32 k = Kernel32.INSTANCE;
        HANDLE event = k.CreateEvent(null, false, false, "QrSnipJava.Show");
        boolean exists = k.GetLastError() == WinError.ERROR_ALREADY_EXISTS;
        if (event == null) return true;
        if (exists) {
            User32Ex.INSTANCE.AllowSetForegroundWindow(-1);
            k.SetEvent(event);
            k.CloseHandle(event);
            return false;
        }
        daemon("show-request", () -> {
            while (k.WaitForSingleObject(event, -1) == 0) onShow.run();
        });
        return true;
    }

    /** Ctrl+Alt+키 단축키를 등록한다. 등록하지 못한 키는 onFailed로 알려 준다. */
    static void listenHotkeys(String keys, IntConsumer onPressed, Consumer<List<String>> onFailed) {
        daemon("hotkeys", () -> {
            List<String> failed = new ArrayList<>();
            for (int i = 0; i < keys.length(); i++) {
                // 0x4000: 누르고 있어도 한 번만 동작
                if (!User32.INSTANCE.RegisterHotKey(null, i, 0x0001 | 0x0002 | 0x4000, keys.charAt(i)))
                    failed.add("Ctrl+Alt+" + keys.charAt(i));
            }
            if (!failed.isEmpty()) onFailed.accept(failed);
            WinUser.MSG msg = new WinUser.MSG();
            while (User32.INSTANCE.GetMessage(msg, null, 0, 0) > 0)
                if (msg.message == WinUser.WM_HOTKEY) onPressed.accept(msg.wParam.intValue());
        });
    }

    static void bringToFront(Window window) {
        window.toFront();
        User32.INSTANCE.SetForegroundWindow(new HWND(Native.getComponentPointer(window)));
    }

    /** 화면에 보이는 창들의 영역을 맨 앞 창부터 차례로 돌려준다. (이 프로그램은 제외) */
    static List<Rectangle> visibleWindows() {
        List<Rectangle> found = new ArrayList<>();
        int self = Kernel32.INSTANCE.GetCurrentProcessId();
        User32.INSTANCE.EnumWindows((HWND hwnd, Pointer data) -> {
            IntByReference pid = new IntByReference();
            User32.INSTANCE.GetWindowThreadProcessId(hwnd, pid);
            if (pid.getValue() == self || !User32.INSTANCE.IsWindowVisible(hwnd)
                    || User32Ex.INSTANCE.IsIconic(hwnd)) return true;
            // WS_EX_TRANSPARENT: 클릭이 통과하는 투명 오버레이 창
            if ((User32.INSTANCE.GetWindowLong(hwnd, WinUser.GWL_EXSTYLE) & 0x20) != 0) return true;
            // DWMWA_CLOAKED: 다른 가상 데스크톱 등에 있어 실제로는 안 보이는 창
            IntByReference cloaked = new IntByReference();
            if (Dwm.INSTANCE.DwmGetWindowAttribute(hwnd, 14, cloaked, 4) == 0 && cloaked.getValue() != 0) return true;
            // DWMWA_EXTENDED_FRAME_BOUNDS: 그림자를 뺀 실제 창 테두리
            RECT r = new RECT();
            if (Dwm.INSTANCE.DwmGetWindowAttribute(hwnd, 9, r, r.size()) != 0) return true;
            Rectangle bounds = r.toRectangle();
            if (bounds.width >= 10 && bounds.height >= 10) found.add(bounds);
            return true;
        }, null);
        return found;
    }

    private static void daemon(String name, Runnable body) {
        Thread thread = new Thread(body, name);
        thread.setDaemon(true);
        thread.start();
    }
}
