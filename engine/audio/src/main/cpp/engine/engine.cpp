#include "trackforge_engine.h"

// Included to validate the Oboe prefab include path from day one; the audio
// callback plumbing (§B/§C) lands in a later milestone.
#include <oboe/Oboe.h>

namespace trackforge {

const char* EngineVersion() {
    return "0.1.0-m1";
}

}  // namespace trackforge
