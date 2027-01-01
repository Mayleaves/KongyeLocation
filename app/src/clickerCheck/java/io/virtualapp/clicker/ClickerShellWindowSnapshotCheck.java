package io.virtualapp.clicker;

import java.util.Arrays;

/** Standalone production-parser fixtures. No Android classes, shell commands, or device input. */
public final class ClickerShellWindowSnapshotCheck {
    private static final String TARGET = "com.example.target/.MainActivity";
    private static final String COMPONENT = "com.example.target/com.example.target.MainActivity";
    private static final String TOKEN = "ab12cd34";
    private static final int HOST_UID = 10001;
    private static final String PREFIX = "连点器:12345678-1234-4abc-8def-123456789abc:";
    private static final String FRAME = "mFrame=[0,24][1080,2300]";
    private static int assertions;

    public static void main(String[] args) {
        focusedFrames();
        identitiesAndDefaultDisplay();
        ambiguousAndMalformedFrames();
        higherWindows();
        visibilityAndMetadata();
        keyboardWindows();
        ownOverlayNonce();
        serialization();
        limits();
        if (args.length > 0) {
            try {
                String actual = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(args[0])), java.nio.charset.StandardCharsets.UTF_8);
                check(ClickerShellWindowSnapshot.parse(actual).valid(), "Actual platform window dump was rejected");
            } catch (java.io.IOException failure) { throw new AssertionError(failure); }
        }
        System.out.println("ClickerShellWindowSnapshotCheck: " + assertions + " assertions passed");
    }

    private static void focusedFrames() {
        ClickerShellWindowSnapshot snapshot = ClickerShellWindowSnapshot.parse(basic());
        check(snapshot.valid(), "Known mFrame fixture was rejected");
        equal(COMPONENT, snapshot.component);
        equal(TOKEN, snapshot.token);
        equal(10002, snapshot.ownerUid);
        equal(0, snapshot.androidUserId);
        equal(0, snapshot.left);
        equal(24, snapshot.top);
        equal(1080, snapshot.right);
        equal(2300, snapshot.bottom);
        equal(0, snapshot.blockers.size());
        check(snapshot.contains(0, 24), "Left/top edges must be inside");
        check(snapshot.contains(1079, 2299), "Last frame pixel must be inside");
        check(!snapshot.contains(1080, 100), "Right edge must be outside");
        check(!snapshot.contains(100, 2300), "Bottom edge must be outside");
        check(!snapshot.contains(-1, 100), "Negative point escaped the frame");
        check(!snapshot.contains(100, 23), "Status bar point escaped the frame");
        check(!snapshot.obstructed(500, 600), "Empty blocker list obstructed a safe point");

        String modern = "Frames: parent=[0,0][1080,2400] display=[0,0][1080,2400]"
                + " frame=[0,24][1080,2300] last=[0,0][1,1]";
        ClickerShellWindowSnapshot frames = ClickerShellWindowSnapshot.parse(basic().replace(FRAME, modern));
        check(frames.valid(), "Known Frames fixture was rejected");
        equal(snapshot.encode(), frames.encode());
        equal(snapshot.encode(), ClickerShellWindowSnapshot.parse(basic().replace("\n", "\r\n")).encode());
        String unrelated = basic().replace(FRAME,
                "mContainingFrame=[0,0][1,1] mShownFrame=[0,0][1,1]\n    " + FRAME);
        equal(snapshot.encode(), ClickerShellWindowSnapshot.parse(unrelated).encode());
        String shortClass = basic().replace(TARGET, "com.example.target/MainActivity");
        equal(COMPONENT, ClickerShellWindowSnapshot.parse(shortClass).component);
        String stub = basic().replace(TARGET, "com.example.host/io.virtualapp.stub.StubActivity$C0");
        equal("com.example.host/io.virtualapp.stub.StubActivity$C0", ClickerShellWindowSnapshot.parse(stub).component);
        String multilineAttrs = basic().replace("ty=BASE_APPLICATION fmt=TRANSLUCENT}",
                "fmt=TRANSLUCENT\n      ty=BASE_APPLICATION}");
        check(ClickerShellWindowSnapshot.parse(multilineAttrs).valid(), "Multiline mAttrs type was rejected");
        String nested = basic().replace("ty=BASE_APPLICATION fmt=TRANSLUCENT}", "sim={adjust=resize}\n      ty=BASE_APPLICATION fmt=TRANSLUCENT}");
        check(ClickerShellWindowSnapshot.parse(nested).valid(), "Nested sim attributes closed the outer block before its window type");
        String hiddenUnknown = window(0, "1234", "DockedStackDivider", 1000, "DOCK_DIVIDER", "mFrame=[0,0][0,0]")
                .replace("mHasSurface=true", "mHasSurface=false").replace("isOnScreen=true", "isOnScreen=false").replace("isVisible=true", "isVisible=false")
                + window(1, TOKEN, TARGET, 10002, "BASE_APPLICATION", FRAME) + tail();
        check(ClickerShellWindowSnapshot.parse(hiddenUnknown).valid(), "A proven hidden system helper window rejected the target");
        String animator = "WINDOW MANAGER ANIMATOR\n    Window #0: WindowStateAnimator{abcd com.example.target/.MainActivity}\n";
        equal(snapshot.encode(), ClickerShellWindowSnapshot.parse(animator + basic()).encode());
        invalid(animator.replace("WindowStateAnimator{", "Window{") + basic());
        invalid(animator.replace("Window #0:", "Window #0") + basic());
    }

    private static void identitiesAndDefaultDisplay() {
        invalid(null);
        invalid("");
        invalid(basic().replace("mCurrentFocus=Window{" + TOKEN + " u0 " + TARGET + "}", "mCurrentFocus=null"));
        invalid(basic().replace("  mCurrentFocus=Window{" + TOKEN + " u0 " + TARGET + "}\n", ""));
        invalid(basic().replace("mCurrentFocus=Window{" + TOKEN, "mCurrentFocus=Window{deadbeef"));
        invalid(basic().replace("mCurrentFocus=Window{" + TOKEN + " u0 " + TARGET,
                "mCurrentFocus=Window{" + TOKEN + " u1 " + TARGET));
        invalid(basic().replace("mCurrentFocus=Window{" + TOKEN + " u0 " + TARGET,
                "mCurrentFocus=Window{" + TOKEN + " u0 com.other/.Other"));
        invalid(basic().replace("mTopFocusedDisplayId=0", "mTopFocusedDisplayId=1"));
        check(ClickerShellWindowSnapshot.parse(basic().replace("  mTopFocusedDisplayId=0\n", "")).valid(),
                "Legacy global-display omission rejected a proved default-display focus window");
        invalid(basic().replace("mTopFocusedDisplayId=0", "mTopFocusedDisplayId=unknown"));
        invalid(basic() + "  mTopFocusedDisplayId=2\n");
        invalid(basic().replace("mDisplayId=0", "mDisplayId=1"));
        invalid(basic().replace("mDisplayId=0 rootTaskId=12", "rootTaskId=12"));
        invalid(basic().replace("mDisplayId=0", "mDisplayId=0 mDisplayId=1"));
        invalid(basic().replace("mDisplayId=0", "mDisplayId=not_a_number"));
        invalid(basic().replace(TOKEN, "zz12cd34"));
        invalid(basic().replace(TARGET, "StatusBar"));
        invalid(basic().replace(TARGET, "Permission dialog"));
        invalid(basic().replace(TARGET, "com.example.target/"));
        invalid(basic().replace(TARGET, "com.example.target/.MainActivity/Extra"));
        invalid(basic().replace(TARGET, "com.example.target/.MainActivity EXITING"));
        invalid(basic().replace("mOwnerUid=10002", "mOwnerUid=1000"));
        invalid(basic().replace("u0", "u2147483648"));
        invalid(basic().replace("ty=BASE_APPLICATION", "ty=APPLICATION_OVERLAY"));
        invalid(basic().replace("ty=BASE_APPLICATION", "ty=OEM_UNDOCUMENTED"));
        String duplicateFocus = basic() + "  mCurrentFocus=Window{" + TOKEN + " u0 " + TARGET + "}\n";
        equal(ClickerShellWindowSnapshot.parse(basic()).encode(),
                ClickerShellWindowSnapshot.parse(duplicateFocus).encode());
        invalid(basic() + "  mCurrentFocus=Window{deadbeef u0 " + TARGET + "}\n");
        invalid(window(0, TOKEN, TARGET, 10002, "BASE_APPLICATION", FRAME)
                + window(1, TOKEN, TARGET, 10002, "BASE_APPLICATION", FRAME) + tail());
        invalid(window(0, TOKEN, "com.other/.Other", 10003, "BASE_APPLICATION", FRAME)
                + window(1, TOKEN, TARGET, 10002, "BASE_APPLICATION", FRAME) + tail());
        invalid(basic().replace("Window #0", "Window #1"));
    }

    private static void ambiguousAndMalformedFrames() {
        String noFrame = basic().replace("    " + FRAME + "\n", "");
        invalid(noFrame);
        invalid(noFrame + "  " + FRAME + "\n");
        invalid(noFrame.replace("  mTopFocusedDisplayId=0",
                "  Unrelated global section:\n    " + FRAME + "\n  mTopFocusedDisplayId=0"));
        for (String frame : Arrays.asList("mFrame=[0,24][0,2300]", "mFrame=[0,24][1080,24]",
                "mFrame=[1080,24][0,2300]", "mFrame=[0,2300][1080,24]",
                "mFrame=[0,24][2147483648,2300]", "mFrame=[0,NaN][1080,2300]",
                "mFrame=Rect(0,24 - 1080,2300)", "mFrame=[0,24,1080,2300]")) {
            invalid(basic().replace(FRAME, frame));
        }
        invalid(basic().replace(FRAME, FRAME + " mFrame=[1,24][1080,2300]"));
        invalid(basic().replace(FRAME, FRAME + "\n    Frames: frame=[0,24][1080,2299]"));
        invalid(basic().replace(FRAME, FRAME + "\n    mFrame=OEM_UNKNOWN"));
        equal(ClickerShellWindowSnapshot.parse(basic()).encode(),
                ClickerShellWindowSnapshot.parse(basic().replace(FRAME, FRAME + "\n    " + FRAME)).encode());
        equal(ClickerShellWindowSnapshot.parse(basic()).encode(), ClickerShellWindowSnapshot.parse(
                basic().replace(FRAME, FRAME + "\n    Frames: frame=[0,24][1080,2300]")).encode());
        String below = window(0, TOKEN, TARGET, 10002, "BASE_APPLICATION", FRAME)
                + "  Window #1 Window{deadbeef u0 Unknown OEM title}:\n"
                + "    mFrame=NOT_SUPPORTED\n" + tail();
        check(ClickerShellWindowSnapshot.parse(below).valid(), "Lower-z unsupported metadata covered the target");
    }

    private static void higherWindows() {
        String overlay = window(0, "1111", "Third party floating window", 10003,
                "APPLICATION_OVERLAY", "mFrame=[200,300][500,600]");
        String target = window(1, TOKEN, TARGET, 10002, "BASE_APPLICATION", FRAME);
        ClickerShellWindowSnapshot snapshot = ClickerShellWindowSnapshot.parse(overlay + target + tail());
        check(snapshot.valid(), "Known visible overlay fixture was rejected");
        equal(1, snapshot.blockers.size());
        check(snapshot.contains(400, 500), "Overlay changed physical frame");
        check(snapshot.obstructed(200, 300), "Blocker left/top pixel was allowed");
        check(snapshot.obstructed(499, 599), "Blocker last pixel was allowed");
        check(!snapshot.obstructed(500, 500), "Blocker right edge was not exclusive");
        check(!snapshot.obstructed(400, 600), "Blocker bottom edge was not exclusive");
        check(!snapshot.obstructed(600, 700), "Uncovered point was blocked");
        String clipped = overlay.replace("[200,300][500,600]", "[-100,0][500,600]");
        ClickerShellWindowSnapshot clip = ClickerShellWindowSnapshot.parse(clipped + target + tail());
        equal(0, clip.blockers.get(0).left);
        equal(24, clip.blockers.get(0).top);

        String bars = window(0, "2222", "StatusBar", 1000, "STATUS_BAR", "mFrame=[0,0][1080,24]")
                + window(1, "3333", "NavigationBar0", 1000, "NAVIGATION_BAR", "mFrame=[0,2300][1080,2400]");
        String framedTarget = window(2, TOKEN, TARGET, 10002, "BASE_APPLICATION", FRAME);
        equal(0, ClickerShellWindowSnapshot.parse(bars + framedTarget + tail()).blockers.size());
        ClickerShellWindowSnapshot edgeToEdge = ClickerShellWindowSnapshot.parse(
                bars + framedTarget.replace(FRAME, "mFrame=[0,0][1080,2400]") + tail());
        equal(2, edgeToEdge.blockers.size());
        check(edgeToEdge.obstructed(500, 10), "Edge-to-edge status bar point was allowed");
        check(edgeToEdge.obstructed(500, 2350), "Edge-to-edge navigation bar point was allowed");
        check(!edgeToEdge.obstructed(500, 500), "System bars blocked the whole screen");
        ClickerShellWindowSnapshot expanded = ClickerShellWindowSnapshot.parse(
                bars.replace("[0,0][1080,24]", "[0,0][1080,2400]") + framedTarget + tail());
        check(expanded.obstructed(500, 1000), "Expanded StatusBar was incorrectly exempted");

        String otherDisplay = "  Window #0 Window{1111 u0 Unknown}:\n    mDisplayId=1\n";
        check(ClickerShellWindowSnapshot.parse(otherDisplay + target + tail()).valid(),
                "Known nondefault-display window blocked the default display");
        invalid(otherDisplay.replace("mDisplayId=1", "mDisplayId=-1") + target + tail());
        invalid(otherDisplay.replace("    mDisplayId=1\n", "") + target + tail());
    }

    private static void visibilityAndMetadata() {
        String overlay = window(0, "1111", "Overlay", 10003, "2038", "mFrame=[200,300][500,600]");
        String target = window(1, TOKEN, TARGET, 10002, "1", FRAME);
        for (String field : Arrays.asList("    isVisible=true\n", "    isOnScreen=true\n",
                "    mHasSurface=true isReadyForDisplay()=true\n", "    mFrame=[200,300][500,600]\n")) {
            invalid(overlay.replace(field, "") + target + tail());
        }
        invalid(overlay.replace("mOwnerUid=10003", "mOwnerUid=unknown") + target + tail());
        invalid(overlay.replace("mOwnerUid=10003", "mOwnerUid=-1") + target + tail());
        invalid(overlay.replace("mOwnerUid=10003 showForAllUsers=false", "showForAllUsers=false") + target + tail());
        ClickerShellWindowSnapshot unknown = ClickerShellWindowSnapshot.parse(overlay.replace("ty=2038", "ty=UNKNOWN_OEM") + target + tail());
        check(unknown.valid() && unknown.obstructed(300, 400), "Unknown foreign window type was not retained as a blocker");
        invalid(overlay.replace("ty=2038", "unknown=2038") + target + tail());
        invalid(overlay.replace("fmt=TRANSLUCENT}", "fmt=TRANSLUCENT") + target + tail());
        invalid(overlay.replace("isVisible=true", "isVisible=maybe") + target + tail());
        invalid(overlay.replace("mHasSurface=true", "mHasSurface=false") + target + tail());
        invalid(overlay.replace("isVisible=true", "isVisible=true isVisible=false") + target + tail());
        invalid(overlay.replace("mOwnerUid=10003", "mOwnerUid=10003 mOwnerUid=10004") + target + tail());
        invalid(overlay.replace("u0 Overlay", "u1 Overlay") + target + tail());
        invalid(overlay.replace("[200,300][500,600]", "[200,300][200,600]") + target + tail());
        ClickerShellWindowSnapshot animating = ClickerShellWindowSnapshot.parse(
                overlay.replace("isVisible=true", "isVisible=false") + target + tail());
        check(animating.valid() && animating.obstructed(300, 400), "On-screen animation was ignored");
        String hidden = "  Window #0 Window{1111 u0 Hidden}:\n    mDisplayId=0\n"
                + "    mHasSurface=false\n    isOnScreen=false\n    isVisible=false\n"
                + "    mFrame=[0,0][0,0]\n";
        check(ClickerShellWindowSnapshot.parse(hidden + target + tail()).valid(), "Proven hidden empty window was rejected");
        invalid(hidden.replace("    isVisible=false\n", "") + target + tail());
        invalid(basic().replace("isVisible=true", "isVisible=false"));
        invalid(basic().replace("isOnScreen=true", "isOnScreen=false"));
    }

    private static void keyboardWindows() {
        String target = window(1, TOKEN, TARGET, 10002, "BASE_APPLICATION", FRAME);
        String ime = window(0, "1111", "InputMethod", 10003, "INPUT_METHOD", FRAME)
                .replace(FRAME, FRAME + "\n    mGivenContentInsets=[0,1600][0,0] mGivenVisibleInsets=[0,1600][0,0]");
        ClickerShellWindowSnapshot shown = ClickerShellWindowSnapshot.parse(ime + target + tail());
        check(shown.valid() && shown.keyboardVisible, "Visible full-frame IME was not reported");
        equal(1624, shown.keyboardTop);
        check(shown.obstructed(400, 600), "IME insets weakened its input blocker");
        ClickerShellWindowSnapshot decoded = ClickerShellWindowSnapshot.decode(shown.encode());
        check(decoded.valid() && decoded.keyboardVisible, "Metadata roundtrip lost the keyboard pause");
        equal(1624, decoded.keyboardTop);
        equal(shown.encode(), decoded.encode());
        String hidden = ime.replace("mHasSurface=true", "mHasSurface=false")
                .replace("isOnScreen=true", "isOnScreen=false").replace("isVisible=true", "isVisible=false");
        ClickerShellWindowSnapshot absent = ClickerShellWindowSnapshot.parse(hidden + target + tail());
        check(absent.valid() && !absent.keyboardVisible, "Hidden IME kept input paused");
        equal(-1, absent.keyboardTop);
        String noInsets = window(0, "1111", "InputMethod", 10003, "2011", FRAME);
        ClickerShellWindowSnapshot fallback = ClickerShellWindowSnapshot.parse(noInsets + target + tail());
        check(fallback.valid() && fallback.keyboardVisible, "Missing IME insets lost the conservative pause");
        equal(24, fallback.keyboardTop);
        String floating = window(0, "1111", "InputMethod", 10003, "INPUT_METHOD", "mFrame=[200,1000][500,1400]");
        ClickerShellWindowSnapshot floatingSnapshot = ClickerShellWindowSnapshot.parse(floating + target + tail());
        check(floatingSnapshot.valid() && floatingSnapshot.keyboardVisible, "Floating keyboard did not pause input");
        equal(-1, floatingSnapshot.keyboardTop);
        String dialog = window(0, "1111", "InputMethod dialog", 10003, "INPUT_METHOD_DIALOG", "mFrame=[0,1600][1080,2300]");
        ClickerShellWindowSnapshot dialogSnapshot = ClickerShellWindowSnapshot.parse(dialog + target + tail());
        check(dialogSnapshot.valid() && dialogSnapshot.keyboardVisible, "IME dialog did not pause input");
        equal(1600, dialogSnapshot.keyboardTop);
        check(!ClickerShellWindowSnapshot.parse(ime.replace("INPUT_METHOD", "SYSTEM_ALERT") + target + tail()).keyboardVisible,
                "Window title alone was accepted as an IME");
        check(!ClickerShellWindowSnapshot.parse(ime.replace("mDisplayId=0", "mDisplayId=1") + target + tail()).keyboardVisible,
                "Another display's keyboard paused the target");
        for (String insets : Arrays.asList("[0,-1][0,0]", "[0,2300][0,0]", "[2000,0][0,0]", "UNKNOWN")) {
            invalid(ime.replace("[0,1600][0,0] mGivenVisibleInsets", insets + " mGivenVisibleInsets") + target + tail());
        }
        invalid(ime.replace("mGivenVisibleInsets=[0,1600][0,0]", "mGivenContentInsets=[0,1][0,0]") + target + tail());
    }

    private static void ownOverlayNonce() {
        String target = window(1, TOKEN, TARGET, 10002, "BASE_APPLICATION", FRAME);
        String own = window(0, "1111", PREFIX + "panel", HOST_UID, "APPLICATION_OVERLAY",
                "mFrame=[200,300][500,600]");
        ClickerShellWindowSnapshot exempt = ClickerShellWindowSnapshot.parse(own + target + tail(), PREFIX, HOST_UID);
        check(exempt.valid(), "Verified own overlay was rejected");
        check(!exempt.obstructed(300, 400), "Verified own overlay was not exempted");
        check(ClickerShellWindowSnapshot.parse(own + target + tail()).obstructed(300, 400),
                "Host package/title alone exempted an overlay");
        check(ClickerShellWindowSnapshot.parse(own + target + tail(), "", HOST_UID).obstructed(300, 400),
                "Empty prefix exempted an overlay");
        check(!ClickerShellWindowSnapshot.parse(own.replace("APPLICATION_OVERLAY", "ACCESSIBILITY_OVERLAY")
                + target + tail(), PREFIX, HOST_UID).obstructed(300, 400), "Verified type 2032 overlay was rejected");
        check(ClickerShellWindowSnapshot.parse(own.replace("mOwnerUid=10001", "mOwnerUid=10003")
                + target + tail(), PREFIX, HOST_UID).obstructed(300, 400), "Copied nonce with foreign UID was exempted");
        check(ClickerShellWindowSnapshot.parse(own.replace("APPLICATION_OVERLAY", "BASE_APPLICATION")
                + target + tail(), PREFIX, HOST_UID).obstructed(300, 400), "Wrong own window type was exempted");
        check(ClickerShellWindowSnapshot.parse(own.replace(PREFIX, "com.example.host/.Overlay")
                + target + tail(), PREFIX, HOST_UID).obstructed(300, 400), "Host title without nonce was exempted");
        check(ClickerShellWindowSnapshot.parse(own + target + tail(),
                PREFIX.replace("12345678", "87654321"), HOST_UID).obstructed(300, 400), "Different nonce was exempted");
        check(ClickerShellWindowSnapshot.parse(own.replace("panel", "panel unknown")
                + target + tail(), PREFIX, HOST_UID).obstructed(300, 400), "Unrestricted kind was exempted");
        for (String prefix : Arrays.asList("连点器:", "连点器:.*:", PREFIX + "panel", PREFIX + "\n",
                PREFIX.replace("4abc", "1abc"), PREFIX.replace("连点器:", "Other:"))) {
            check(!ClickerShellWindowSnapshot.parse(own + target + tail(), prefix, HOST_UID).valid(),
                    "Malformed own prefix was accepted");
        }
        check(!ClickerShellWindowSnapshot.parse(own + target + tail(), PREFIX, -1).valid(),
                "Unverified host UID exempted an overlay");
    }

    private static void serialization() {
        String fixture = window(0, "1111", "Overlay", 10003, "APPLICATION_OVERLAY", "mFrame=[200,300][500,600]")
                + window(1, TOKEN, TARGET, 10002, "BASE_APPLICATION", FRAME) + tail();
        ClickerShellWindowSnapshot snapshot = ClickerShellWindowSnapshot.parse(fixture);
        String encoded = snapshot.encode();
        equal("3|" + COMPONENT + "|" + TOKEN + "|0|24|1080|2300|10002|0|0|-1|1|200,300,500,600", encoded);
        ClickerShellWindowSnapshot decoded = ClickerShellWindowSnapshot.decode(encoded);
        check(decoded.valid(), "Metadata roundtrip was rejected");
        equal(encoded, decoded.encode());
        check(decoded.obstructed(300, 400), "Roundtrip lost blocker metadata");
        check(!decoded.obstructed(600, 700), "Roundtrip widened a blocker");
        try {
            decoded.blockers.clear();
            throw new AssertionError("Blocker list was mutable");
        } catch (UnsupportedOperationException expected) { assertions++; }
        for (String invalid : Arrays.asList(null, "", "3|", encoded + "|extra", "1|" + encoded.substring(2), "2|" + encoded.substring(2),
                encoded.replace("|10002|0|", "|1000|0|"), encoded.replace("|10002|0|", "|10002|1|"),
                encoded.replace("|10002|0|", "|-1|0|"), encoded.replace("|10002|0|", "|10002|-1|"),
                encoded.replace("|0|-1|1|", "|false|-1|1|"), encoded.replace("|0|-1|1|", "|0|100|1|"),
                encoded.replace("|0|-1|1|", "|1|-2|1|"), encoded.replace("|0|-1|1|", "|1|2300|1|"),
                encoded.replace("|0|-1|1|", "|1|23|1|"),
                encoded.replace(COMPONENT, TARGET), encoded.replace(TOKEN, "not_hex"),
                encoded.replace("|0|24|", "|-0|24|"), encoded.replace("|0|24|", "|00|24|"),
                encoded.replace("|0|24|", "|+0|24|"), encoded.replace("|1080|", "|2147483648|"),
                encoded.replace("|1080|", "|0|"), encoded.replace("|2300|", "|24|"),
                encoded.replace("|1|200,", "|0|200,"), encoded.replace("|1|200,", "|-1|200,"),
                encoded.replace("|1|200,", "|01|200,"), encoded.replace("200,300,500,600", "0,0,1080,2400"),
                encoded.replace("200,300,500,600", "200,300,200,600"),
                encoded.replace("200,300,500,600", "200,300,500,600,700"), encoded + "\n")) {
            check(!ClickerShellWindowSnapshot.decode(invalid).valid(), "Malformed metadata was decoded");
        }
        equal("", ClickerShellWindowSnapshot.parse(null).encode());
        check(!ClickerShellWindowSnapshot.decode(null).contains(0, 0), "Unavailable metadata had a frame");
        check(ClickerShellWindowSnapshot.decode(null).obstructed(0, 0), "Unavailable metadata permitted input");
    }

    private static void limits() {
        char[] oversized = new char[ClickerShellWindowSnapshot.MAX_DUMP_CHARS + 1];
        Arrays.fill(oversized, ' ');
        invalid(new String(oversized));
        invalid(basic() + '\0');
        char[] wire = new char[8193];
        Arrays.fill(wire, 'x');
        check(!ClickerShellWindowSnapshot.decode(new String(wire)).valid(), "Unbounded wire metadata was decoded");
        StringBuilder crowded = new StringBuilder();
        for (int i = 0; i < 65; i++) crowded.append(window(i, Integer.toHexString(i + 1), "Overlay", 10003,
                "2038", "mFrame=[200,300][500,600]"));
        crowded.append(window(65, TOKEN, TARGET, 10002, "1", FRAME)).append(tail());
        invalid(crowded.toString());
    }

    private static String basic() { return window(0, TOKEN, TARGET, 10002, "BASE_APPLICATION", FRAME) + tail(); }

    private static String tail() {
        return "  mTopFocusedDisplayId=0\n  mCurrentFocus=Window{" + TOKEN + " u0 " + TARGET + "}\n";
    }

    private static String window(int index, String token, String title, int owner, String type, String frame) {
        return "  Window #" + index + " Window{" + token + " u" + owner / 100000 + " " + title + "}:\n"
                + "    mDisplayId=0 rootTaskId=12\n"
                + "    mOwnerUid=" + owner + " showForAllUsers=false\n"
                + "    mAttrs={(0,0)(fillxfill) ty=" + type + " fmt=TRANSLUCENT}\n"
                + "    mViewVisibility=0x0 mHaveFrame=true mObscured=false\n"
                + "    mHasSurface=true isReadyForDisplay()=true\n"
                + "    isOnScreen=true\n    isVisible=true\n    " + frame + "\n";
    }

    private static void invalid(String text) {
        ClickerShellWindowSnapshot snapshot = ClickerShellWindowSnapshot.parse(text);
        check(!snapshot.valid(), "Unsafe window fixture was accepted");
        equal("", snapshot.encode());
        check(snapshot.obstructed(500, 500), "Unsafe metadata permitted input");
    }

    private static void equal(Object expected, Object actual) {
        check(expected.equals(actual), "Expected " + expected + ", got " + actual);
    }

    private static void check(boolean condition, String message) {
        assertions++;
        if (!condition) throw new AssertionError(message);
    }
}
