package com.lyricpulse.windows

import com.lyricpulse.shared.platform.AudioCaptureMode
import com.lyricpulse.shared.platform.AudioSpectrumCaptureProvider
import com.lyricpulse.shared.platform.SpectrumFrame
import com.lyricpulse.shared.visualizer.Radix2Fft
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Captures Windows internal playback audio via WASAPI Loopback (AUDCLNT_STREAMFLAGS_LOOPBACK)
 * without opening any microphone input. Streams normalized 44.1kHz mono 16-bit PCM into Radix2Fft.
 */
class WindowsWasapiLoopbackCapture : AudioSpectrumCaptureProvider {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _spectrumFlow = MutableStateFlow(SpectrumFrame())
    override val spectrumFlow: StateFlow<SpectrumFrame> = _spectrumFlow.asStateFlow()

    @Volatile
    private var requestedBands: Int = 64

    @Volatile
    var isLoopbackActive: Boolean = false
        private set

    private val capturing = AtomicBoolean(false)
    private var captureJob: Job? = null

    @Volatile
    private var workerProcess: Process? = null

    override fun startCapture(bandCount: Int) {
        requestedBands = bandCount.coerceIn(16, 256)
        if (!capturing.compareAndSet(false, true)) return

        captureJob = scope.launch {
            while (isActive && capturing.get()) {
                runLoopbackWorker()
                isLoopbackActive = false
                publishCadenceFallback()
                if (capturing.get()) {
                    delay(2_000L)
                }
            }
        }
    }

    override fun stopCapture() {
        capturing.set(false)
        isLoopbackActive = false
        captureJob?.cancel()
        captureJob = null
        runCatching { workerProcess?.destroyForcibly() }
        workerProcess = null
        publishCadenceFallback()
    }

    private fun publishCadenceFallback() {
        _spectrumFlow.value = SpectrumFrame(
            bands = FloatArray(requestedBands),
            captureMode = AudioCaptureMode.CADENCE_FALLBACK
        )
    }

    private suspend fun runLoopbackWorker() {
        val command = buildWasapiHelperCommand()
        val process = runCatching {
            ProcessBuilder(
                "powershell.exe",
                "-NoProfile",
                "-NonInteractive",
                "-ExecutionPolicy",
                "Bypass",
                "-Command",
                command
            )
                .redirectErrorStream(false)
                .start()
        }.getOrNull() ?: return

        workerProcess = process
        val input = BufferedInputStream(process.inputStream, 8192)
        val buffer = ByteArray(2048) // 1024 mono 16-bit LE samples
        val samples = ShortArray(1024)
        var silentFrames = 0

        runCatching {
            while (capturing.get()) {
                var offset = 0
                while (offset < buffer.size && capturing.get()) {
                    val read = input.read(buffer, offset, buffer.size - offset)
                    if (read <= 0) {
                        offset = -1
                        break
                    }
                    offset += read
                }
                if (offset < 0) break

                isLoopbackActive = true
                var peakAbs = 0
                for (i in 0 until 1024) {
                    val lo = buffer[2 * i].toInt() and 0xFF
                    val hi = buffer[2 * i + 1].toInt()
                    val sample = ((hi shl 8) or lo).toShort()
                    samples[i] = sample
                    val absVal = kotlin.math.abs(sample.toInt())
                    if (absVal > peakAbs) peakAbs = absVal
                }

                if (peakAbs < 8) {
                    silentFrames++
                    if (silentFrames > 25) {
                        publishCadenceFallback()
                    }
                } else {
                    silentFrames = 0
                    _spectrumFlow.value = Radix2Fft.pcmToSpectrumFrame(
                        samples = samples,
                        sampleCount = 1024,
                        bandCount = requestedBands,
                        sampleRate = 44_100,
                        captureMode = AudioCaptureMode.INTERNAL_PLAYBACK
                    )
                }
            }
        }

        isLoopbackActive = false
        runCatching { process.destroyForcibly() }
        if (workerProcess === process) {
            workerProcess = null
        }
    }

    private fun buildWasapiHelperCommand(): String = """
§code = @'
using System;
using System.IO;
using System.Runtime.InteropServices;

namespace LyricPulse.Audio {
    [ComImport, Guid("BCDE0395-E52F-467C-8E3D-C4579291692E")]
    internal class MMDeviceEnumeratorCom { }

    [ComImport, Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    internal interface IMMDeviceEnumerator {
        int EnumAudioEndpoints(int dataFlow, int dwStateMask, out IntPtr ppDevices);
        int GetDefaultAudioEndpoint(int dataFlow, int role, out IMMDevice ppEndpoint);
    }

    [ComImport, Guid("D666063F-1587-4E43-81F1-B948E807363F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    internal interface IMMDevice {
        int Activate(ref Guid iid, int dwClsCtx, IntPtr pActivationParams, [MarshalAs(UnmanagedType.IUnknown)] out object ppInterface);
    }

    [ComImport, Guid("1CB9AD4C-DBFA-4C32-B178-C2F568A703B2"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    internal interface IAudioClient {
        int Initialize(int shareMode, int streamFlags, long hnsBufferDuration, long hnsPeriodicity, IntPtr pFormat, ref Guid audioSessionGuid);
        int GetBufferSize(out uint pNumBufferFrames);
        int GetStreamLatency(out long phnsLatency);
        int GetCurrentPadding(out uint pNumPaddingFrames);
        int IsFormatSupported(int shareMode, IntPtr pFormat, out IntPtr ppClosestMatch);
        int GetMixFormat(out IntPtr ppDeviceFormat);
        int GetDevicePeriod(out long phnsDefaultDevicePeriod, out long phnsMinimumDevicePeriod);
        int Start();
        int Stop();
        int Reset();
        int SetEventHandle(IntPtr eventHandle);
        int GetService(ref Guid riid, [MarshalAs(UnmanagedType.IUnknown)] out object ppv);
    }

    [ComImport, Guid("C8ADBD64-E71E-48A0-A4DE-185C395CD317"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    internal interface IAudioCaptureClient {
        int GetBuffer(out IntPtr ppData, out uint pNumFramesToRead, out uint pdwFlags, out ulong pu64DevicePosition, out ulong pu64QPCPosition);
        int ReleaseBuffer(uint numFramesRead);
        int GetNextPacketSize(out uint pNumFramesInNextPacket);
    }

    [StructLayout(LayoutKind.Sequential)]
    internal struct WAVEFORMATEX {
        public ushort wFormatTag;
        public ushort nChannels;
        public uint nSamplesPerSec;
        public uint nAvgBytesPerSec;
        public ushort nBlockAlign;
        public ushort wBitsPerSample;
        public ushort cbSize;
    }

    public static class WasapiLoopback {
        private static readonly Guid IID_IAudioClient = new Guid("1CB9AD4C-DBFA-4C32-B178-C2F568A703B2");
        private static readonly Guid IID_IAudioCaptureClient = new Guid("C8ADBD64-E71E-48A0-A4DE-185C395CD317");

        public static void Run() {
            var enumerator = (IMMDeviceEnumerator)new MMDeviceEnumeratorCom();
            IMMDevice device;
            Marshal.ThrowExceptionForHR(enumerator.GetDefaultAudioEndpoint(0, 1, out device)); // eRender, eMultimedia

            object clientObj;
            var iidClient = IID_IAudioClient;
            Marshal.ThrowExceptionForHR(device.Activate(ref iidClient, 23, IntPtr.Zero, out clientObj));
            var client = (IAudioClient)clientObj;

            IntPtr formatPtr;
            Marshal.ThrowExceptionForHR(client.GetMixFormat(out formatPtr));
            var wfx = (WAVEFORMATEX)Marshal.PtrToStructure(formatPtr, typeof(WAVEFORMATEX));
            bool isFloat = (wfx.wFormatTag == 3) || (wfx.wFormatTag == 0xFFFE && wfx.wBitsPerSample == 32);

            Guid emptyGuid = Guid.Empty;
            // AUDCLNT_SHAREMODE_SHARED = 0, AUDCLNT_STREAMFLAGS_LOOPBACK = 0x00020000
            Marshal.ThrowExceptionForHR(client.Initialize(0, 0x00020000, 400000, 0, formatPtr, ref emptyGuid));

            object captureObj;
            var iidCapture = IID_IAudioCaptureClient;
            Marshal.ThrowExceptionForHR(client.GetService(ref iidCapture, out captureObj));
            var capture = (IAudioCaptureClient)captureObj;

            Marshal.ThrowExceptionForHR(client.Start());
            Stream stdout = Console.OpenStandardOutput();
            byte[] outBuf = new byte[2048];
            int outOffset = 0;

            double srcStep = (double)wfx.nSamplesPerSec / 44100.0;
            if (srcStep <= 0.1) srcStep = 1.0;

            while (true) {
                uint packetFrames;
                if (capture.GetNextPacketSize(out packetFrames) != 0) break;
                if (packetFrames == 0) {
                    System.Threading.Thread.Sleep(6);
                    continue;
                }

                while (packetFrames > 0) {
                    IntPtr dataPtr;
                    uint framesRead;
                    uint flags;
                    ulong pos, qpc;
                    if (capture.GetBuffer(out dataPtr, out framesRead, out flags, out pos, out qpc) != 0) break;

                    bool silent = (flags & 0x2) != 0;
                    int ch = Math.Max(1, (int)wfx.nChannels);
                    int frameBytes = wfx.nBlockAlign;

                    for (double fi = 0.0; fi < framesRead; fi += srcStep) {
                        int idx = (int)fi;
                        float mono = 0f;
                        if (!silent) {
                            IntPtr framePtr = IntPtr.Add(dataPtr, idx * frameBytes);
                            if (isFloat) {
                                for (int c = 0; c < ch; c++) {
                                    int bits = Marshal.ReadInt32(framePtr, c * 4);
                                    mono += BitConverter.ToSingle(BitConverter.GetBytes(bits), 0);
                                }
                                mono /= ch;
                            } else if (wfx.wBitsPerSample == 16) {
                                for (int c = 0; c < ch; c++) {
                                    mono += Marshal.ReadInt16(framePtr, c * 2) / 32768f;
                                }
                                mono /= ch;
                            }
                        }
                        int pcm = (int)Math.Max(-32767, Math.Min(32767, mono * 32767f));
                        outBuf[outOffset++] = (byte)(pcm & 0xFF);
                        outBuf[outOffset++] = (byte)((pcm >> 8) & 0xFF);
                        if (outOffset >= outBuf.Length) {
                            stdout.Write(outBuf, 0, outBuf.Length);
                            stdout.Flush();
                            outOffset = 0;
                        }
                    }

                    capture.ReleaseBuffer(framesRead);
                    if (capture.GetNextPacketSize(out packetFrames) != 0) break;
                }
            }
        }
    }
}
'@
Add-Type -TypeDefinition §code -Language CSharp
[LyricPulse.Audio.WasapiLoopback]::Run()
""".trimIndent().replace("§", "$")
}
