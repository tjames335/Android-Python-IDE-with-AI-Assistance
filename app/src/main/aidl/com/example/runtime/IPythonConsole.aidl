package com.example.runtime;

interface IPythonConsole {
    String sourceChunk(int offset);
    void emit(int kind, String text, int line);
    String readLine(String prompt);
}
