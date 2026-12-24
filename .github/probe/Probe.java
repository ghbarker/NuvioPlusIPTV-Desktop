import com.sun.jna.platform.win32.*;
import com.sun.jna.ptr.PointerByReference;

public class Probe {
    static void say(String s) { System.out.println("::notice::" + s); }
    public static void main(String[] args) {
        say("CoInitializeEx " + Ole32.INSTANCE.CoInitializeEx(null, Ole32.COINIT_MULTITHREADED) + " CLSCTX_ALL " + WTypes.CLSCTX_ALL);
        var line = new StringBuilder();
        for (String iid : new String[] { "00000000-0000-0000-C000-000000000046", "DCB00000-570F-4A9B-8D69-199FDBA5723B", "DCB00008-570F-4A9B-8D69-199FDBA5723B" }) {
            for (int context : new int[] { 0x1, 0x4, 0x17 }) {
                var found = new PointerByReference();
                var hr = Ole32.INSTANCE.CoCreateInstance(new Guid.CLSID("{DCB00C01-570F-4A9B-8D69-199FDBA5723B}"), null, context,
                    new Guid.IID("{" + iid + "}"), found);
                line.append(iid, 0, 8).append(" ctx ").append(context).append(" -> 0x").append(Integer.toHexString(hr.intValue())).append("; ");
            }
        }
        say(line.toString());
    }
}
