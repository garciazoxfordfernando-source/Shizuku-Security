package com.example.core.shizuku;

interface IShizukuShellService {
    int getUid() = 1;
    String getSeContext() = 2;
    String execCommand(in String[] argv, long timeoutMs) = 3;
    void destroy() = 16777114;
}
