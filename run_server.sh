#!/bin/sh

if [ $# -ne 1 ] ; then
    echo "usage $0 <port_no>"
    exit 1
fi

javac -cp "lib/gson-2.8.9.jar" -d bin src/*.java src/server/*.java

java -cp "bin:lib/gson-2.8.9.jar" Server $1
