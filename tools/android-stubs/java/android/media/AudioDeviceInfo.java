package android.media;
public class AudioDeviceInfo  {
public static final int TYPE_USB_DEVICE = 11; public static final int TYPE_USB_HEADSET = 22; public static final int TYPE_USB_ACCESSORY = 12; public static final int TYPE_WIRED_HEADSET = 3; public static final int TYPE_BUILTIN_MIC = 15; public int getId() { return 0; } public int getType() { return 0; } public boolean isSource() { return false; } public CharSequence getProductName() { return null; } public int[] getChannelCounts() { return new int[0]; } public int[] getSampleRates() { return new int[0]; }
}
