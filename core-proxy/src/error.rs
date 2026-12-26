use thiserror::Error;

#[derive(Debug, Error)]
pub enum ProxyError {
    #[error("invalid configuration: {0}")]
    InvalidConfig(String),

    #[error("media not found: {0}")]
    MediaNotFound(String),

    #[error("openlist resolve failed: {0}")]
    OpenList(String),

    #[error("upstream HTTP error {status}: {message}")]
    UpstreamHttp { status: u16, message: String },

    #[error("upstream link expired or rejected (HTTP {0})")]
    LinkExpired(u16),

    #[error("network error: {0}")]
    Network(#[from] reqwest::Error),

    #[error("io error: {0}")]
    Io(#[from] std::io::Error),

    #[error("invalid range: {0}")]
    InvalidRange(String),

    #[error("request cancelled")]
    Cancelled,
}

pub type ProxyResult<T> = Result<T, ProxyError>;
