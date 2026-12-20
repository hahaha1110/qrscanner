package qrsnip;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.net.IDN;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.multi.qrcode.QRCodeMultiReader;

/** 이미지에서 QR 코드를 찾아 내용을 돌려준다. */
final class QrDecoder {
    private static final int PAD = 24;
    private static final Pattern WEB = Pattern.compile("(https?)://([^/?#]+)(.*)", Pattern.CASE_INSENSITIVE);

    private QrDecoder() { }

    /** @param all true면 넓은 화면을 구역별로도 훑어 모든 QR을 모은다. */
    static List<String> decode(BufferedImage source, boolean all) {
        Set<String> texts = new LinkedHashSet<>(decodeAtScales(source, 1, 2, 3, 0.5));
        int w = source.getWidth(), h = source.getHeight();
        int tile = Math.max(800, Math.max(w, h) / 4);
        if ((!texts.isEmpty() && !all) || (w <= tile && h <= tile)) return new ArrayList<>(texts);

        // 복잡한 화면 속 작은 QR은 한 번에 못 찾을 수 있어 절반씩 겹치는 구역으로 나눠 다시 본다.
        int step = tile / 2;
        List<Rectangle> areas = new ArrayList<>();
        for (int y = 0; y == 0 || y + step < h; y += step)
            for (int x = 0; x == 0 || x + step < w; x += step)
                areas.add(new Rectangle(x, y, Math.min(tile, w - x), Math.min(tile, h - y)));
        List<List<String>> found = areas.parallelStream()
                .map(a -> decodeAtScales(source.getSubimage(a.x, a.y, a.width, a.height), 1, 2))
                .collect(Collectors.toList());
        found.forEach(texts::addAll);
        return new ArrayList<>(texts);
    }

    private static List<String> decodeAtScales(BufferedImage source, double... scales) {
        for (double scale : scales) {
            double w = source.getWidth() * scale, h = source.getHeight() * scale;
            if (scale > 1 && w * h > 2.6e6) continue; // 큰 이미지의 확대는 구역별 검사가 맡는다
            if (w < 10 || h < 10) continue;
            BufferedImage padded = pad(source, (int) w, (int) h);
            int pw = padded.getWidth(), ph = padded.getHeight();
            int[] pixels = padded.getRGB(0, 0, pw, ph, null, 0, pw);
            List<String> found = read(pixels, pw, ph);
            if (!found.isEmpty()) return found;

            // 색이 반전된 QR(다크 모드): 여백은 흰색으로 두고 안쪽만 뒤집는다.
            for (int y = PAD; y < ph - PAD; y++)
                for (int x = PAD; x < pw - PAD; x++) pixels[y * pw + x] ^= 0xFFFFFF;
            found = read(pixels, pw, ph);
            if (!found.isEmpty()) return found;
        }
        return new ArrayList<>();
    }

    /** 테두리에 바짝 붙여 잘라도 인식되도록 흰 여백을 둘러 준다. */
    private static BufferedImage pad(BufferedImage source, int w, int h) {
        BufferedImage result = new BufferedImage(w + PAD * 2, h + PAD * 2, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = result.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, result.getWidth(), result.getHeight());
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(source, PAD, PAD, w, h, null);
        g.dispose();
        return result;
    }

    private static List<String> read(int[] pixels, int w, int h) {
        BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(w, h, pixels)));
        Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        QRCodeMultiReader reader = new QRCodeMultiReader();
        Set<String> texts = new LinkedHashSet<>();
        try {
            for (Result r : reader.decodeMultiple(bitmap, hints)) add(texts, r);
        } catch (ReaderException | RuntimeException notFound) {
            // QR과 비슷한 무늬를 해석하다 실패한 것도 '없음'으로 본다.
        }
        if (texts.isEmpty()) {
            try {
                add(texts, reader.decode(bitmap, hints));
            } catch (ReaderException | RuntimeException notFound) {
                // 없음
            }
        }
        return new ArrayList<>(texts);
    }

    private static void add(Set<String> texts, Result r) {
        if (r.getText() != null && !r.getText().isEmpty()) texts.add(r.getText());
    }

    /** 웹 주소이면 열 수 있는 URI를, 아니면 null을 돌려준다. http/https만 허용한다. */
    static URI toWebUrl(String text) {
        String t = text.trim();
        if (t.regionMatches(true, 0, "www.", 0, 4)) t = "http://" + t;
        Matcher m = WEB.matcher(t);
        if (!m.matches()) return null;
        try {
            String authority = m.group(2);
            if (!authority.chars().allMatch(c -> c < 128)) authority = IDN.toASCII(authority); // 한글 도메인
            URI uri = new URI(m.group(1).toLowerCase() + "://" + authority + escape(m.group(3)));
            return uri.getHost() == null ? null : uri;
        } catch (Exception invalid) {
            return null;
        }
    }

    /** 한글, 공백처럼 주소에 그대로 쓸 수 없는 글자를 %XX로 바꾼다. 이미 바뀐 부분은 그대로 둔다. */
    private static String escape(String s) {
        StringBuilder out = new StringBuilder();
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < bytes.length; i++) {
            int c = bytes[i] & 0xFF;
            boolean keep = c == '%'
                    ? i + 2 < bytes.length && Character.digit(bytes[i + 1], 16) >= 0 && Character.digit(bytes[i + 2], 16) >= 0
                    : c < 128 && (Character.isLetterOrDigit(c) || "-._~:/?#@!$&'()*+,;=".indexOf(c) >= 0);
            if (keep) out.append((char) c);
            else out.append(String.format("%%%02X", c));
        }
        return out.toString();
    }
}
