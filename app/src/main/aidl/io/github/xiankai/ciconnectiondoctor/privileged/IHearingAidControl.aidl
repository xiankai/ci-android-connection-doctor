package io.github.xiankai.ciconnectiondoctor.privileged;

interface IHearingAidControl {
    void destroy() = 16777114;

    int[] snapshot(String address) = 1;

    boolean setAshaAllowed(String address, boolean allowed) = 2;

    boolean connectAsha(String address) = 3;

    boolean restartCochlearApp() = 4;

    boolean stopCochlearApp() = 5;

    void exitWhenClientDies(IBinder client) = 6;

    void keepPauseWithoutGuard() = 7;

    boolean cochlearAppHoldsLink(String address) = 8;

    String cochlearBackgroundMode() = 9;

    boolean setCochlearBackgroundMode(String mode) = 10;

    boolean setCochlearBluetoothGranted(boolean granted) = 11;
}
