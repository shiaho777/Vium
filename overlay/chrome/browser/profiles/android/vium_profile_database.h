#ifndef CHROME_BROWSER_PROFILES_ANDROID_VIUM_PROFILE_DATABASE_H_
#define CHROME_BROWSER_PROFILES_ANDROID_VIUM_PROFILE_DATABASE_H_

namespace base {
class FilePath;
}

namespace leveldb_proto {
class ProtoDatabaseProvider;
}

namespace vium {

leveldb_proto::ProtoDatabaseProvider& GetLocalProfileDatabase(
    const base::FilePath& directory);

}

#endif
