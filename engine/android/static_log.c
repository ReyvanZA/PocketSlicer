/* Stands in for Android's log library in pslice_static (see engine/CMakeLists.txt). */
#include <stdio.h>

int __android_log_write(int priority, const char *tag, const char *text)
{
    (void) priority;
    fprintf(stderr, "%s: %s\n", tag ? tag : "", text ? text : "");
    return 1;
}
