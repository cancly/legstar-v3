package org.legstar.cobol.io;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * On Cobol output, we may have to insert Record Descriptor Words to comply with
 * the RECFM=V or RECFM=VB formats.
 * <p>
 * External streams are buffered; in-memory byte buffers can be written directly.
 */
public class CobolOutputStream extends RecordOutputStream {

	/**
	 * How many bytes were actually written.
	 */
	private long bytesWritten;

	/**
	 * Wrap an output stream for the default fixed block record format.
	 * 
	 * @param os the output stream
	 */
	public CobolOutputStream(OutputStream os) {
		this(os, CobolRecordFormat.FB);
	}

	/**
	 * Wrap an output stream for the given block record format.
	 * 
	 * @param os    the output stream
	 * @param recfm the output record format
	 */
	public CobolOutputStream(OutputStream os, CobolRecordFormat recfm) {
		super(recordOutputStream(bufferedOutputStream(os), recfm));
	}

	/**
	 * How many cobol bytes were written so far
	 * 
	 * @return number of cobol bytes written
	 */
	public long getBytesWritten() {
		return bytesWritten;
	}

	@Override
	public void write(int b) throws IOException {
		super.write(b);
		bytesWritten += 1;
	}

	@Override
	public void write(byte[] buffer, int offset, int length) throws IOException {
		out.write(buffer, offset, length);
		bytesWritten += length;
	}

	@Override
	public void endRecord() throws IOException {
		((RecordOutputStream) out).endRecord();
	}

	/**
	 * Wraps an output stream as a record-aware output stream.
	 * 
	 * @param os    the underlying output stream
	 * @param recfm the cobol record format
	 * @return a record-aware output stream
	 */
	private static RecordOutputStream recordOutputStream(OutputStream os, CobolRecordFormat recfm) {
		switch (recfm) {
		case V:
			return new RecfmVOutputStream(os);
		case VB:
			return new RecfmVBOutputStream(os);
		default:
			return new RecfmFBOutputStream(os);
		}
	}

	/**
	 * Wraps an output stream into a buffered output stream if needed.
	 * 
	 * @param os the underlying output stream
	 * @return the destination, buffered when needed
	 */
	private static OutputStream bufferedOutputStream(OutputStream os) {
		return os instanceof java.io.ByteArrayOutputStream || os instanceof BufferedOutputStream ? os : new BufferedOutputStream(os);
	}

}
