#![forbid(unsafe_code)]

fn main() {
    let code = storecore_media_broker::client::run(std::env::args_os().skip(1));
    std::process::exit(code);
}
