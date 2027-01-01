package com.beenm.bnm.core.shizuku;

interface IBnmShellService {
    boolean sendKeyEvent(int keyCode) = 1;
    boolean runShellCommand(String command) = 2;
    void destroy() = 16777114;
}
