package main

import (
	"fmt"
	"os"
	"path/filepath"
	"time"

	"golang.org/x/sys/unix"
)

// stderrFile 保持文件对象存活，避免 GC 提前关闭
var stderrFile *os.File

// startStderrCapture 把 fd 2 重定向到 <app cache>/logs/go-stderr.log。
// Go runtime 的 panic / fatal error 是直接 write(2) 到 fd 2 的，Android 应用进程的 fd 2 默认是
// /dev/null，崩溃信息会全丢；重定向到文件后即使进程立刻 abort，内容也已落盘。
func startStderrCapture(home string) {
	if home == "" {
		return
	}

	dir := filepath.Clean(filepath.Join(home, "..", "..", "cache", "logs"))
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return
	}

	path := filepath.Join(dir, "go-stderr.log")

	if fi, err := os.Stat(path); err == nil && fi.Size() > 512*1024 {
		_ = os.Truncate(path, 0)
	}

	f, err := os.OpenFile(path, os.O_CREATE|os.O_WRONLY|os.O_APPEND, 0o600)
	if err != nil {
		return
	}

	if err := unix.Dup3(int(f.Fd()), 2, 0); err != nil {
		_ = f.Close()
		return
	}

	stderrFile = f

	fmt.Fprintf(os.Stderr, "\n=== go stderr capture start pid=%d time=%s ===\n", os.Getpid(), time.Now().Format("15:04:05.000"))
}
