package com.example.runtime;
import com.example.runtime.IPythonConsole;

interface IPythonWorker {
    int execute(String path, IPythonConsole console);
    oneway void stop();
}
