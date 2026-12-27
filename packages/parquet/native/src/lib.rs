use arrow_json::{reader::infer_json_schema_from_iterator, ArrayWriter, ReaderBuilder};
use std::{
    ffi::{c_char, CStr, CString},
    fs::{File, OpenOptions},
    path::Path,
    sync::Arc,
};

fn process(
    path: &Path,
    rows: Option<&str>,
    columns: &str,
    limit: usize,
) -> Result<String, Box<dyn std::error::Error>> {
    if let Some(text) = rows {
        let values: Vec<serde_json::Value> = serde_json::from_str(text)?;
        if values.is_empty() || values.iter().any(|v| !v.is_object()) {
            return Err("expected a nonempty vector of records".into());
        }
        let schema = Arc::new(infer_json_schema_from_iterator(values.iter().map(Ok))?);
        let mut decoder = ReaderBuilder::new(schema.clone()).build_decoder()?;
        // The caller has created the file, and gives it its name afterwards.
        let mut file = OpenOptions::new().write(true).truncate(true).open(path)?;
        {
            let properties = parquet::file::properties::WriterProperties::builder()
                .set_compression(parquet::basic::Compression::ZSTD(Default::default()))
                .build();
            let mut writer =
                parquet::arrow::ArrowWriter::try_new(&mut file, schema, Some(properties))?;
            for part in values.chunks(8192) {
                decoder.serialize(part)?;
                if let Some(batch) = decoder.flush()? {
                    writer.write(&batch)?;
                }
            }
            writer.close()?;
        }
        return Ok(String::new());
    }
    let names: Vec<String> = serde_json::from_str(columns)?;
    let file = File::open(path)?;
    let mut builder = parquet::arrow::arrow_reader::ParquetRecordBatchReaderBuilder::try_new(file)?;
    if !names.is_empty() {
        let indices = names
            .iter()
            .map(|name| builder.schema().index_of(name))
            .collect::<Result<Vec<_>, _>>()?;
        let mask = parquet::arrow::ProjectionMask::roots(builder.parquet_schema(), indices);
        builder = builder.with_projection(mask);
    }
    let reader = builder.with_limit(limit).build()?;
    let mut output = ArrayWriter::new(Vec::new());
    let mut remaining = limit;
    for batch in reader {
        let batch = batch?;
        let n = remaining.min(batch.num_rows());
        output.write(&batch.slice(0, n))?;
        remaining -= n;
        if remaining == 0 {
            break;
        }
    }
    output.finish()?;
    Ok(String::from_utf8(output.into_inner())?)
}

// All inputs are borrowed, NUL-terminated strings. Only the matching release
// function owns the returned allocation. No panic crosses the C boundary.
#[no_mangle]
pub unsafe extern "C" fn jez_parquet_file(
    path: *const c_char,
    rows: *const c_char,
    columns: *const c_char,
    limit: usize,
) -> *mut c_char {
    let result = std::panic::catch_unwind(|| {
        let path = Path::new(CStr::from_ptr(path).to_str()?);
        let input = if rows.is_null() {
            None
        } else {
            Some(CStr::from_ptr(rows).to_str()?)
        };
        process(path, input, CStr::from_ptr(columns).to_str()?, limit)
    });
    let text = match result {
        Ok(Ok(value)) => value,
        Ok(Err(e)) => format!("!{e}"),
        Err(_) => "!codec panic".into(),
    };
    CString::new(text)
        .unwrap_or_else(|_| CString::new("!invalid response").unwrap())
        .into_raw()
}

#[no_mangle]
pub unsafe extern "C" fn jez_parquet_release(text: *mut c_char) {
    drop(CString::from_raw(text));
}
