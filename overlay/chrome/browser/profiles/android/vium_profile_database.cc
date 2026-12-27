#include "chrome/browser/profiles/android/vium_profile_database.h"

#include <map>

#include "base/check.h"
#include "base/files/file_path.h"
#include "base/no_destructor.h"
#include "base/sequence_checker.h"
#include "components/leveldb_proto/public/proto_database_provider.h"

namespace vium {
namespace {

class ProfileDatabases {
 public:
  leveldb_proto::ProtoDatabaseProvider& Get(const base::FilePath& directory) {
    DCHECK_CALLED_ON_VALID_SEQUENCE(sequence_checker_);
    CHECK(directory.IsAbsolute() && !directory.ReferencesParent());
    return databases_.try_emplace(directory, directory).first->second;
  }

 private:
  SEQUENCE_CHECKER(sequence_checker_);
  std::map<base::FilePath, leveldb_proto::ProtoDatabaseProvider> databases_;
};

}

leveldb_proto::ProtoDatabaseProvider& GetLocalProfileDatabase(
    const base::FilePath& directory) {
  static base::NoDestructor<ProfileDatabases> databases;
  return databases->Get(directory);
}

}
