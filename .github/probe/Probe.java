import com.sun.jna.Function;
import com.sun.jna.Native;
import com.sun.jna.platform.win32.*;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

public class Probe {
    static void say(String s) { System.out.println("::notice::" + s); }
    public static void main(String[] args) {
        try {
            say("CoInitializeEx " + Ole32.INSTANCE.CoInitializeEx(null, Ole32.COINIT_MULTITHREADED));
            say("parsed " + new Guid.CLSID("{DCB00C01-570F-4A9B-8D69-199FDBA5723B}").toGuidString());
            var found = new PointerByReference();
            var created = Ole32.INSTANCE.CoCreateInstance(
                new Guid.CLSID("{DCB00C01-570F-4A9B-8D69-199FDBA5723B}"), null, WTypes.CLSCTX_ALL,
                new Guid.IID("{DCB00008-570F-4A9B-8D69-199FDBA5723B}"), found);
            say("CoCreateInstance 0x" + Integer.toHexString(created.intValue()));
            if (created.intValue() < 0) return;
            var manager = found.getValue();
            var table = manager.getPointer(0);
            var get = Function.getFunction(table.getPointer(3L * Native.POINTER_SIZE), Function.ALT_CONVENTION);
            var cost = new IntByReference(-1);
            var hr = get.invokeInt(new Object[] { manager, cost, null });
            say("GetCost hr 0x" + Integer.toHexString(hr) + " cost 0x" + Integer.toHexString(cost.getValue()));
        } catch (Throwable t) {
            say("threw " + t);
        }
    }
}
