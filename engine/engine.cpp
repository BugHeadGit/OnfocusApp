// Onfocus engine: menjalankan FFmpeg dan menyalakannya lagi kalau rekaman terputus.
#include <windows.h>
#include <atomic>
#include <thread>
#include <iostream>
#include <string>

static std::atomic<bool> stopFlag{false};

static std::string utf8(const std::wstring& w) {
    int n = WideCharToMultiByte(CP_UTF8, 0, w.c_str(), -1, nullptr, 0, nullptr, nullptr);
    std::string s(n, 0);
    WideCharToMultiByte(CP_UTF8, 0, w.c_str(), -1, &s[0], n, nullptr, nullptr);
    s.resize(n - 1);
    return s;
}
static void say(const std::string& s) { std::cout << s << std::endl; }

static long long fileSize(const std::wstring& p) {
    HANDLE h = CreateFileW(p.c_str(), GENERIC_READ, FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE,
                           nullptr, OPEN_EXISTING, 0, nullptr);
    if (h == INVALID_HANDLE_VALUE) return 0;
    LARGE_INTEGER s{};
    GetFileSizeEx(h, &s);
    CloseHandle(h);
    return s.QuadPart;
}

int wmain(int argc, wchar_t** argv) {
    if (argc < 4) { say("ERROR argumen kurang"); return 1; }
    std::wstring dir = argv[1], fps = argv[2], mic = argv[3];

    wchar_t self[MAX_PATH];
    GetModuleFileNameW(nullptr, self, MAX_PATH);
    std::wstring ffmpeg = self;
    ffmpeg = ffmpeg.substr(0, ffmpeg.find_last_of(L"\\/") + 1) + L"ffmpeg.exe";

    // Laptop dan layar tidak boleh tidur selama merekam
    SetThreadExecutionState(ES_CONTINUOUS | ES_SYSTEM_REQUIRED | ES_DISPLAY_REQUIRED);

    // FFmpeg ikut mati kalau engine mati
    HANDLE job = CreateJobObjectW(nullptr, nullptr);
    JOBOBJECT_EXTENDED_LIMIT_INFORMATION li{};
    li.BasicLimitInformation.LimitFlags = JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE;
    SetInformationJobObject(job, JobObjectExtendedLimitInformation, &li, sizeof(li));

    std::thread([] {
        std::string line;
        while (std::getline(std::cin, line))
            if (line.rfind("stop", 0) == 0) break;
        stopFlag = true;
    }).detach();

    SECURITY_ATTRIBUTES sa{sizeof(sa), nullptr, TRUE};
    HANDLE log = CreateFileW((dir + L"\\onfocus.log").c_str(), FILE_APPEND_DATA, FILE_SHARE_READ,
                             &sa, OPEN_ALWAYS, FILE_ATTRIBUTE_NORMAL, nullptr);
    SYSTEMTIME t;
    GetLocalTime(&t);
    wchar_t stamp[64];
    swprintf(stamp, 64, L"%04d%02d%02d-%02d%02d%02d", t.wYear, t.wMonth, t.wDay, t.wHour, t.wMinute, t.wSecond);

    int quickFails = 0;
    for (int part = 1; !stopFlag; part++) {
        ULARGE_INTEGER freeBytes{};
        if (GetDiskFreeSpaceExW(dir.c_str(), &freeBytes, nullptr, nullptr) && freeBytes.QuadPart < 500ULL << 20) {
            say("ERROR Penyimpanan hampir penuh (sisa di bawah 500 MB)");
            return 1;
        }
        std::wstring out = dir + L"\\Onfocus-" + stamp + L"-bagian" + std::to_wstring(part) + L".mkv";
        std::wstring cmd = L"\"" + ffmpeg + L"\" -y -hide_banner -loglevel warning"
            L" -thread_queue_size 1024 -f gdigrab -framerate " + fps + L" -i desktop";
        if (mic != L"-") cmd += L" -thread_queue_size 1024 -f dshow -i audio=\"" + mic + L"\" -c:a aac -b:a 160k";
        cmd += L" -vf scale=trunc(iw/2)*2:trunc(ih/2)*2 -c:v libx264 -preset ultrafast -crf 23"
               L" -pix_fmt yuv420p -flush_packets 1 \"" + out + L"\"";

        HANDLE rd, wr;
        CreatePipe(&rd, &wr, &sa, 0);
        SetHandleInformation(wr, HANDLE_FLAG_INHERIT, 0);
        STARTUPINFOW si{};
        si.cb = sizeof(si);
        si.dwFlags = STARTF_USESTDHANDLES;
        si.hStdInput = rd;
        si.hStdOutput = log;
        si.hStdError = log;
        PROCESS_INFORMATION pi{};
        if (!CreateProcessW(nullptr, &cmd[0], nullptr, nullptr, TRUE, CREATE_NO_WINDOW, nullptr, nullptr, &si, &pi)) {
            say("ERROR ffmpeg.exe tidak bisa dijalankan");
            return 1;
        }
        AssignProcessToJobObject(job, pi.hProcess);
        CloseHandle(rd);
        say("REC " + utf8(out));

        ULONGLONG start = GetTickCount64(), lastGrow = start;
        long long last = 0;
        while (WaitForSingleObject(pi.hProcess, 500) == WAIT_TIMEOUT) {
            if (stopFlag) {
                DWORD n;
                WriteFile(wr, "q\n", 2, &n, nullptr);
                if (WaitForSingleObject(pi.hProcess, 15000) == WAIT_TIMEOUT) TerminateProcess(pi.hProcess, 1);
                break;
            }
            long long size = fileSize(out);
            if (size > last) { last = size; lastGrow = GetTickCount64(); }
            else if (GetTickCount64() - lastGrow > 30000) TerminateProcess(pi.hProcess, 1); // macet
        }
        CloseHandle(wr);
        CloseHandle(pi.hProcess);
        CloseHandle(pi.hThread);
        if (stopFlag) break;

        quickFails = GetTickCount64() - start < 5000 ? quickFails + 1 : 0;
        if (quickFails >= 3) { say("ERROR Rekaman gagal dimulai. Cek onfocus.log atau pilih tanpa mikrofon"); return 1; }
        say("RESTART");
        Sleep(1000);
    }
    say("STOPPED");
    return 0;
}
