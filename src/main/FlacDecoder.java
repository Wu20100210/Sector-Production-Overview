package main;

import java.io.*;

/**
 * A small FLAC decoder used to convert audio into a temporary WAV file, because Mindustry's
 * audio engine only ships decoders for WAV, MP3 and OGG.
 *
 * <p>Supports the parts of the format that real music files use: fixed and LPC subframes,
 * Rice-coded residuals, constant/verbatim subframes, wasted bits and the three stereo
 * decorrelation modes. Output is 16-bit PCM, which the engine can always play.</p>
 */
public final class FlacDecoder{


    private FlacDecoder(){}

    /** Enables per-frame tracing on stderr; used for diagnosing unusual files. */
    public static boolean debug = false;

    /** CRC-16 as used by FLAC (polynomial 0x8005, initial value 0). */
    static int crc16(byte[] data, int offset, int length){
        int crc = 0;
        for(int i = 0; i < length; i++){
            crc ^= (data[offset + i] & 0xFF) << 8;
            for(int bit = 0; bit < 8; bit++){
                crc = (crc & 0x8000) != 0 ? (crc << 1) ^ 0x8005 : crc << 1;
                crc &= 0xFFFF;
            }
        }
        return crc;
    }

    /** @return true when the bytes start with the FLAC stream marker. */
    public static boolean isFlac(byte[] data){
        return data != null && data.length >= 4
            && data[0] == 'f' && data[1] == 'L' && data[2] == 'a' && data[3] == 'C';
    }

    /** Decodes [flac] into a WAV byte array (16-bit PCM). */
    public static byte[] decode(byte[] flac) throws IOException{
        ByteArrayOutputStream pcm = new ByteArrayOutputStream();
        Info info = readInfo(flac);
        decodePcm(flac, info, pcm);

        ByteArrayOutputStream out = new ByteArrayOutputStream(pcm.size() + 44);
        WaveHeader.writeHeaderBytes(out, info.rate, info.channels, pcm.size());
        pcm.writeTo(out);
        return out.toByteArray();
    }

    /**
     * Decodes [flac] into a ready-to-play WAV byte array.
     *
     * The exact output size is known from the stream info, so the PCM is written straight into
     * the final array: one allocation, no temporary file and no second copy.
     */
    public static byte[] decodeToArray(byte[] flac) throws IOException{
        Info info = readInfo(flac);
        long dataLength = info.totalSamples * info.channels * 2L;

        if(info.totalSamples <= 0 || dataLength >= Integer.MAX_VALUE - 44 || info.rate <= 0 || info.channels <= 0){
            return decode(flac);
        }

        byte[] wav = new byte[(int)(44 + dataLength)];
        ArrayWindow window = new ArrayWindow(wav, 44);

        decodePcm(flac, info, window);

        ByteArrayOutputStream header = new ByteArrayOutputStream(44);
        WaveHeader.writeHeaderBytes(header, info.rate, info.channels, window.count());

        byte[] headerBytes = header.toByteArray();
        System.arraycopy(headerBytes, 0, wav, 0, 44);

        return wav;
    }

    /** Writes bytes into a slice of an existing array. */
    private static final class ArrayWindow extends OutputStream{
        final byte[] target;
        int pos;
        final int start;

        ArrayWindow(byte[] target, int start){
            this.target = target;
            this.start = start;
            this.pos = start;
        }

        int count(){
            return pos - start;
        }

        public void write(int b){
            target[pos++] = (byte)b;
        }

        public void write(byte[] b, int off, int len){
            System.arraycopy(b, off, target, pos, len);
            pos += len;
        }
    }

    /**
     * Decodes [flac] into a WAV file.
     *
     * The PCM data is streamed straight to the file, so decoding a long track does not keep the
     * whole waveform in memory.
     *
     * @return the number of decoded samples per channel
     */
    public static long decodeTo(byte[] flac, File target) throws IOException{
        Info info = readInfo(flac);
        long expectedBytes = info.totalSamples > 0 ? info.totalSamples * info.channels * 2L : -1;

        if(expectedBytes >= 0 && expectedBytes < Integer.MAX_VALUE){
            try(BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(target), 64 * 1024)){
                WaveHeader.writeHeaderBytes(out, info.rate, info.channels, expectedBytes);
                decodePcm(flac, info, out);
                out.flush();
            }
            return info.totalSamples;
        }

        //unknown length: buffer the PCM so the header can be written with the real size
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(1024 * 1024);
        long samples = decodePcm(flac, info, buffer);

        try(BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(target), 64 * 1024)){
            WaveHeader.writeHeaderBytes(out, info.rate, info.channels, buffer.size());
            buffer.writeTo(out);
        }

        return samples;
    }

    /** Decodes the frame stream into 16-bit PCM bytes. */
    private static long decodePcm(byte[] flac, Info info, OutputStream pcm) throws IOException{
        if(!isFlac(flac)) throw new IOException("not a FLAC stream");
        if(info.rate <= 0 || info.channels <= 0 || info.channels > 2){
            throw new IOException("unsupported FLAC layout");
        }

        BitIn bits = new BitIn(flac, info.firstFrameByte);
        long decoded = 0;
        int frameIndex = 0;

        while(bits.remaining() > 16){
            bits.align();
            int frameStart = (int)bits.bytePos;

            if(!bits.hasSync() && !bits.seekSync()) break;

            Frame frame;
            try{
                frame = readFrame(bits);
            }catch(Throwable e){
                throw new IOException("corrupt FLAC frame at sample " + decoded, e);
            }
            if(frame == null) break;

            int shift = frame.bps - 16;
            for(int i = 0; i < frame.blockSize; i++){
                for(int c = 0; c < frame.channels; c++){
                    int sample = frame.samples[c][i];
                    if(shift > 0) sample >>= shift;
                    if(sample > 32767) sample = 32767;
                    if(sample < -32768) sample = -32768;
                    pcm.write(sample & 0xFF);
                    pcm.write((sample >> 8) & 0xFF);
                }
            }

            decoded += frame.blockSize;
            int crcRead = (int)bits.readBits(16);   // frame CRC-16
            bits.align();

            int frameEnd = (int)bits.bytePos;
            int crcComputed = crc16(flac, frameStart, frameEnd - 2 - frameStart);

            if(debug){
                System.err.printf("frame %d start=%d end=%d samples=%d ch=%d crc=%04X/%04X%n",
                    frameIndex, frameStart, frameEnd, frame.blockSize, frame.channels, crcRead, crcComputed);
            }
            frameIndex++;

            if(info.totalSamples > 0 && decoded >= info.totalSamples) break;
        }

        return decoded;
    }

    //region stream info

    static class Info{
        int rate, channels, bps;
        long totalSamples;
        int firstFrameByte;
    }

    static Info readInfo(byte[] data) throws IOException{
        Info info = new Info();
        int p = 4;
        boolean last = false;

        while(!last){
            if(p + 4 > data.length) throw new IOException("truncated FLAC metadata");
            int header = data[p] & 0xFF;
            last = (header & 0x80) != 0;
            int type = header & 0x7F;
            int len = ((data[p + 1] & 0xFF) << 16) | ((data[p + 2] & 0xFF) << 8) | (data[p + 3] & 0xFF);
            p += 4;

            if(type == 0){
                if(p + 34 > data.length) throw new IOException("truncated stream info");
                info.rate = ((data[p + 10] & 0xFF) << 12) | ((data[p + 11] & 0xFF) << 4) | ((data[p + 12] & 0xFF) >> 4);
                info.channels = ((data[p + 12] & 0x0E) >> 1) + 1;
                info.bps = ((((data[p + 12] & 0x01) << 4) | ((data[p + 13] & 0xFF) >> 4)) + 1);
                info.totalSamples = ((long)(data[p + 13] & 0x0F) << 32)
                    | ((long)(data[p + 14] & 0xFF) << 24)
                    | ((long)(data[p + 15] & 0xFF) << 16)
                    | ((long)(data[p + 16] & 0xFF) << 8)
                    | (data[p + 17] & 0xFF);
            }

            p += len;
        }

        info.firstFrameByte = p;
        return info;
    }

    //endregion

    //region bit reader

    /** Reads bits MSB-first, with a byte-at-a-time buffer. */
    static final class BitIn{
        final byte[] data;
        long bytePos;
        int bitBuffer;
        int bitCount;

        BitIn(byte[] data, int byteOffset){
            this.data = data;
            this.bytePos = byteOffset;
        }

        long remaining(){
            return (long)(data.length - bytePos) * 8L + bitCount;
        }

        int readBit(){
            if(bitCount == 0){
                if(bytePos >= data.length) throw new ArrayIndexOutOfBoundsException("end of stream");
                bitBuffer = data[(int)bytePos++] & 0xFF;
                bitCount = 8;
            }
            bitCount--;
            return (bitBuffer >> bitCount) & 1;
        }

        long readBits(int n){
            long value = 0;
            for(int i = 0; i < n; i++) value = (value << 1) | readBit();
            return value;
        }

        long readSigned(int n){
            long value = readBits(n);
            long sign = 1L << (n - 1);
            return (value & sign) != 0 ? value - (1L << n) : value;
        }

        int readUnary(){
            int count = 0;
            while(readBit() == 0){
                if(++count > (1 << 24)) throw new IllegalStateException("unary overflow");
            }
            return count;
        }

        void align(){
            bitCount = 0;
        }

        boolean hasSync(){
            long savePos = bytePos;
            int saveBits = bitCount;
            int saveBuffer = bitBuffer;

            try{
                long sync = readBits(14);
                boolean ok = sync == 0x3FFE;
                if(ok){
                    bytePos = savePos;
                    bitCount = saveBits;
                    bitBuffer = saveBuffer;
                }
                return ok;
            }catch(ArrayIndexOutOfBoundsException e){
                return false;
            }
        }

        /** Moves to the next byte-aligned 0xFFF8 sync word. */
        boolean seekSync(){
            align();
            while(bytePos + 2 < data.length){
                if((data[(int)bytePos] & 0xFF) == 0xFF && (data[(int)bytePos + 1] & 0xFE) == 0xF8){
                    //check the 14-bit sync and the reserved bit
                    int b2 = data[(int)bytePos + 1] & 0xF8;
                    if(b2 == 0xF8 || b2 == 0xF0) return true;
                }
                bytePos++;
            }
            return false;
        }
    }

    //endregion

    //region frames

    static final class Frame{
        int blockSize;
        int channels;
        int bps;
        int[][] samples;
    }

    static Frame readFrame(BitIn bits){
        bits.readBits(14);
        bits.readBit();                    // reserved
        int variable = (int)bits.readBit();
        int blockCode = (int)bits.readBits(4);
        int rateCode = (int)bits.readBits(4);
        int channelCode = (int)bits.readBits(4);
        int bpsCode = (int)bits.readBits(3);
        bits.readBit();                    // reserved

        //frame or sample number, UTF-8 style
        int first = (int)bits.readBits(8);
        int extra = utf8ExtraBytes(first);
        if(extra > 0) bits.readBits(extra * 8);

        int blockSize;
        if(blockCode == 1) blockSize = 192;
        else if(blockCode >= 2 && blockCode <= 5) blockSize = 576 << (blockCode - 2);
        else if(blockCode == 6) blockSize = (int)bits.readBits(8) + 1;
        else if(blockCode == 7) blockSize = (int)bits.readBits(16) + 1;
        else if(blockCode >= 8) blockSize = 256 << (blockCode - 8);
        else return null;

        if(rateCode == 12) bits.readBits(8);
        else if(rateCode == 13 || rateCode == 14) bits.readBits(16);

        int frameBps;
        switch(bpsCode){
            case 1: frameBps = 8; break;
            case 2: frameBps = 12; break;
            case 4: frameBps = 16; break;
            case 5: frameBps = 20; break;
            case 6: frameBps = 24; break;
            case 7: frameBps = 32; break;
            default: frameBps = 16; break;
        }

        int frameChannels;
        if(channelCode <= 7) frameChannels = channelCode + 1;
        else if(channelCode <= 10) frameChannels = 2;
        else return null;

        bits.readBits(8);                  // CRC-8 of the header

        int[][] samples = new int[frameChannels][];
        for(int c = 0; c < frameChannels; c++){
            int channelBps = frameBps;
            //the side channel of a decorrelated frame stores one extra bit
            if((channelCode == 8 && c == 1) || (channelCode == 9 && c == 0) || (channelCode == 10 && c == 1)){
                channelBps = frameBps + 1;
            }
            samples[c] = readSubframe(bits, blockSize, channelBps);
        }

        if(channelCode == 8){              // left / side
            for(int i = 0; i < blockSize; i++) samples[1][i] = samples[0][i] - samples[1][i];
        }else if(channelCode == 9){        // side / right
            for(int i = 0; i < blockSize; i++) samples[0][i] = samples[1][i] + samples[0][i];
        }else if(channelCode == 10){       // mid / side
            for(int i = 0; i < blockSize; i++){
                int mid = samples[0][i];
                int side = samples[1][i];
                mid = (mid << 1) | (side & 1);
                samples[0][i] = (mid + side) >> 1;
                samples[1][i] = (mid - side) >> 1;
            }
        }

        Frame frame = new Frame();
        frame.blockSize = blockSize;
        frame.channels = frameChannels;
        frame.bps = frameBps;
        frame.samples = samples;
        return frame;
    }

    private static int utf8ExtraBytes(int first){
        if((first & 0x80) == 0) return 0;
        if((first & 0xE0) == 0xC0) return 1;
        if((first & 0xF0) == 0xE0) return 2;
        if((first & 0xF8) == 0xF0) return 3;
        if((first & 0xFC) == 0xF8) return 4;
        if((first & 0xFE) == 0xFC) return 5;
        return 6;
    }

    static int[] readSubframe(BitIn bits, int blockSize, int bps){
        bits.readBit();                    // zero padding
        int type = (int)bits.readBits(6);

        int wastedBits = 0;
        if(bits.readBit() == 1){
            wastedBits = bits.readUnary() + 1;
        }

        int realBps = bps - wastedBits;

        if(realBps <= 0 || realBps > 32) throw new IllegalStateException("bad sample size " + realBps);

        int[] samples = new int[blockSize];

        if(type == 0){                     // constant
            int value = (int)bits.readSigned(realBps);
            for(int i = 0; i < blockSize; i++) samples[i] = value;
        }else if(type == 1){               // verbatim
            for(int i = 0; i < blockSize; i++) samples[i] = (int)bits.readSigned(realBps);
        }else if(type >= 8){               // LPC
            int order = (type & 0x1F) + 1;
            if(order > blockSize) throw new IllegalStateException("LPC order too large");

            for(int i = 0; i < order; i++) samples[i] = (int)bits.readSigned(realBps);

            int rawPrecision = (int)bits.readBits(4);
            int precision = rawPrecision == 0 ? 16 : rawPrecision + 1;
            int shift = (int)bits.readSigned(5);

            int[] coefficients = new int[order];
            for(int i = 0; i < order; i++) coefficients[i] = (int)bits.readSigned(precision);

            int[] residual = readResidual(bits, blockSize, order);
            for(int i = order; i < blockSize; i++){
                long sum = 0;
                for(int j = 0; j < order; j++) sum += (long)coefficients[j] * samples[i - j - 1];
                samples[i] = (int)(residual[i - order] + (shift > 0 ? (sum >> shift) : sum));
            }
        }else{                             // fixed (type 2..6 -> order 0..4)
            int order = type - 2;
            if(order > 4) throw new IllegalStateException("bad fixed order " + order);

            for(int i = 0; i < order; i++) samples[i] = (int)bits.readSigned(realBps);

            int[] residual = readResidual(bits, blockSize, order);
            for(int i = order; i < blockSize; i++){
                long sum;
                switch(order){
                    case 0: sum = 0; break;
                    case 1: sum = samples[i - 1]; break;
                    case 2: sum = 2L * samples[i - 1] - samples[i - 2]; break;
                    case 3: sum = 3L * samples[i - 1] - 3L * samples[i - 2] + samples[i - 3]; break;
                    case 4: sum = 4L * samples[i - 1] - 6L * samples[i - 2] + 4L * samples[i - 3] - samples[i - 4]; break;
                    default: throw new IllegalStateException("bad fixed order");
                }
                samples[i] = (int)(residual[i - order] + sum);
            }
        }

        if(wastedBits > 0){
            for(int i = 0; i < blockSize; i++) samples[i] <<= wastedBits;
        }

        return samples;
    }

    static int[] readResidual(BitIn bits, int blockSize, int order){
        int method = (int)bits.readBits(2);
        if(method > 1) throw new IllegalStateException("bad residual method " + method);

        //method 0 uses 4-bit Rice parameters, method 1 ("Rice2") uses 5-bit ones
        int parameterBits = method == 0 ? 4 : 5;
        int escapeCode = (1 << parameterBits) - 1;

        int partitionOrder = (int)bits.readBits(4);
        int partitions = 1 << partitionOrder;

        //the block is split into equal partitions; the first one also holds the warm-up samples
        if(blockSize % partitions != 0) throw new IllegalStateException("bad partition count");
        int partitionSize = blockSize / partitions;

        int count = blockSize - order;
        int[] residual = new int[count];
        int index = 0;

        for(int partition = 0; partition < partitions; partition++){
            int wanted = partition == 0 ? partitionSize - order : partitionSize;
            int parameter = (int)bits.readBits(parameterBits);

            if(parameter == escapeCode){
                int rawBits = (int)bits.readBits(5);
                for(int i = 0; i < wanted; i++){
                    residual[index++] = rawBits == 0 ? 0 : (int)bits.readSigned(rawBits);
                }
            }else{
                for(int i = 0; i < wanted; i++){
                    int quotient = bits.readUnary();
                    long value = ((long)quotient << parameter) | bits.readBits(parameter);
                    residual[index++] = (value & 1) != 0 ? (int)(-(value >> 1) - 1) : (int)(value >> 1);
                }
            }
        }

        return residual;
    }

    //endregion

    //region wav output

    static final class WaveHeader{

        static void writeHeaderBytes(OutputStream out, int rate, int channels, long dataLength) throws IOException{
            int byteRate = rate * channels * 2;
            int blockAlign = channels * 2;

            writeAscii(out, "RIFF");
            writeIntLE(out, (int)(36 + dataLength));
            writeAscii(out, "WAVE");
            writeAscii(out, "fmt ");
            writeIntLE(out, 16);
            writeShortLE(out, 1);
            writeShortLE(out, channels);
            writeIntLE(out, rate);
            writeIntLE(out, byteRate);
            writeShortLE(out, blockAlign);
            writeShortLE(out, 16);
            writeAscii(out, "data");
            writeIntLE(out, (int)dataLength);
        }

        private static void writeAscii(OutputStream out, String value) throws IOException{
            out.write(value.getBytes("ISO-8859-1"));
        }

        private static void writeIntLE(OutputStream out, int value) throws IOException{
            out.write(value & 0xFF);
            out.write((value >> 8) & 0xFF);
            out.write((value >> 16) & 0xFF);
            out.write((value >> 24) & 0xFF);
        }

        private static void writeShortLE(OutputStream out, int value) throws IOException{
            out.write(value & 0xFF);
            out.write((value >> 8) & 0xFF);
        }
    }

    static final class CountingOutputStream extends OutputStream{
        final OutputStream target;
        long count;

        CountingOutputStream(OutputStream target){
            this.target = target;
        }

        public void write(int b) throws IOException{
            target.write(b);
            count++;
        }

        public void write(byte[] b, int off, int len) throws IOException{
            target.write(b, off, len);
            count += len;
        }

        public void flush() throws IOException{
            target.flush();
        }
    }

    //endregion
}
